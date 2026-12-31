#include "model.h"
#include <d3d11.h>
#include <d3dcompiler.h>
#include <wrl/client.h>
#include <new>
using Microsoft::WRL::ComPtr;
static const char source[] =
#include "hlsl.h"
#include "vertex.h"
#include "hlslFragment.h"
#include "surface.h"
    "}";

struct Part {
  ComPtr<ID3D11Buffer> vertices, indices;
  ComPtr<ID3D11ShaderResourceView> maps[5];
  ComPtr<ID3D11SamplerState> samplers[5];
  int count;
};

struct Renderer {
  ComPtr<ID3D11Device> d;
  ComPtr<ID3D11DeviceContext> ctx;
  ComPtr<ID3D11VertexShader> vs;
  ComPtr<ID3D11PixelShader> ps;
  ComPtr<ID3D11InputLayout> layout;
  ComPtr<ID3D11Buffer> constants;
  ComPtr<ID3D11RasterizerState> raster[2][2][2];
  ComPtr<ID3D11BlendState> blend[2];
  ComPtr<ID3D11DepthStencilState> depth[2];
  ComPtr<ID3D11Texture2D> color, resolve, staging;
  ComPtr<ID3D11RenderTargetView> rtv;
  ComPtr<ID3D11DepthStencilView> dsv;
  Part *parts = nullptr;
  int samples = 1, w = 0, h = 0;
  ~Renderer() { delete[] parts; }
  ComPtr<ID3D11Query> frequency, start, rendered, copied;
  HRESULT init(int vendor, char *name);
  HRESULT resize(int width, int height);
};

static const char *failure(HRESULT hr, const char *fallback) {
  if (hr == E_OUTOFMEMORY)
    return "D3D11 out of memory";
  if (hr == DXGI_ERROR_DEVICE_REMOVED || hr == DXGI_ERROR_DEVICE_RESET ||
      hr == DXGI_ERROR_DEVICE_HUNG)
    return "D3D11 device lost; recreate renderer";
  return fallback;
}
#define TRY(expr)                                                              \
  do {                                                                         \
    HRESULT hr_ = (expr);                                                      \
    if (FAILED(hr_))                                                           \
      return hr_;                                                              \
  } while (0)
// Production uses the OS default hardware adapter. Only the test binary
// supplies a vendor ID or requests timestamp queries.
HRESULT Renderer::init(int vendor, char *name) {
  ComPtr<IDXGIAdapter1> adapter;
  if (vendor) {
    ComPtr<IDXGIFactory1> factory;
    TRY(CreateDXGIFactory1(IID_PPV_ARGS(&factory)));
    for (UINT i = 0;; i++) {
      TRY(factory->EnumAdapters1(i, &adapter));
      DXGI_ADAPTER_DESC1 desc{};
      TRY(adapter->GetDesc1(&desc));
      if (desc.VendorId == (UINT)vendor &&
          !(desc.Flags & 2u /* DXGI_ADAPTER_FLAG_SOFTWARE */))
        break;
    }
  }
  D3D_FEATURE_LEVEL level = D3D_FEATURE_LEVEL_11_0;
  TRY(D3D11CreateDevice(
      adapter.Get(),
      vendor ? D3D_DRIVER_TYPE_UNKNOWN : D3D_DRIVER_TYPE_HARDWARE, nullptr, 0,
      &level, 1, D3D11_SDK_VERSION, &d, nullptr, &ctx));
  if (name) {
    ComPtr<IDXGIDevice> dxgi;
    ComPtr<IDXGIAdapter> actual;
    DXGI_ADAPTER_DESC desc{};
    TRY(d.As(&dxgi));
    TRY(dxgi->GetAdapter(&actual));
    TRY(actual->GetDesc(&desc));
    if (!WideCharToMultiByte(CP_UTF8, 0, desc.Description, -1, name, 512,
                             nullptr, nullptr))
      return E_FAIL;
    D3D11_QUERY_DESC query{D3D11_QUERY_TIMESTAMP_DISJOINT, 0};
    TRY(d->CreateQuery(&query, &frequency));
    query.Query = D3D11_QUERY_TIMESTAMP;
    TRY(d->CreateQuery(&query, &start));
    TRY(d->CreateQuery(&query, &rendered));
    TRY(d->CreateQuery(&query, &copied));
  }
  UINT a = 0, b = 0;
  if (SUCCEEDED(d->CheckMultisampleQualityLevels(DXGI_FORMAT_B8G8R8A8_UNORM, 4,
                                                 &a)) &&
      SUCCEEDED(
          d->CheckMultisampleQualityLevels(DXGI_FORMAT_D32_FLOAT, 4, &b)) &&
      a && b)
    samples = 4;
  ComPtr<ID3DBlob> v, p;
  TRY(D3DCompile(source, sizeof(source) - 1, nullptr, nullptr, nullptr, "vs",
                 "vs_5_0", 0, 0, &v, nullptr));
  TRY(D3DCompile(source, sizeof(source) - 1, nullptr, nullptr, nullptr, "ps",
                 "ps_5_0", 0, 0, &p, nullptr));
  TRY(d->CreateVertexShader(v->GetBufferPointer(), v->GetBufferSize(), nullptr,
                            &vs));
  TRY(d->CreatePixelShader(p->GetBufferPointer(), p->GetBufferSize(), nullptr,
                           &ps));
  D3D11_INPUT_ELEMENT_DESC fields[] = {
      {"POSITION", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 0,
       D3D11_INPUT_PER_VERTEX_DATA, 0},
      {"NORMAL", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 12,
       D3D11_INPUT_PER_VERTEX_DATA, 0},
      {"TANGENT", 0, DXGI_FORMAT_R32G32B32A32_FLOAT, 0, 24,
       D3D11_INPUT_PER_VERTEX_DATA, 0},
      {"TEXCOORD", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 40,
       D3D11_INPUT_PER_VERTEX_DATA, 0},
      {"COLOR", 0, DXGI_FORMAT_R32G32B32A32_FLOAT, 0, 48,
       D3D11_INPUT_PER_VERTEX_DATA, 0}};
  TRY(d->CreateInputLayout(fields, 5, v->GetBufferPointer(), v->GetBufferSize(),
                           &layout));
  D3D11_BUFFER_DESC buffer = {};
  buffer.ByteWidth = 208;
  buffer.BindFlags = D3D11_BIND_CONSTANT_BUFFER;
  TRY(d->CreateBuffer(&buffer, nullptr, &constants));
  for (int i = 0; i < 2; i++) {
    D3D11_BLEND_DESC desc = {};
    auto &rt = desc.RenderTarget[0];
    rt.BlendEnable = i;
    rt.SrcBlend = rt.SrcBlendAlpha = D3D11_BLEND_ONE;
    rt.DestBlend = rt.DestBlendAlpha = D3D11_BLEND_INV_SRC_ALPHA;
    rt.BlendOp = rt.BlendOpAlpha = D3D11_BLEND_OP_ADD;
    rt.RenderTargetWriteMask = D3D11_COLOR_WRITE_ENABLE_ALL;
    TRY(d->CreateBlendState(&desc, &blend[i]));
    D3D11_DEPTH_STENCIL_DESC z = {};
    z.DepthEnable = TRUE;
    z.DepthWriteMask =
        i ? D3D11_DEPTH_WRITE_MASK_ZERO : D3D11_DEPTH_WRITE_MASK_ALL;
    z.DepthFunc = D3D11_COMPARISON_LESS;
    TRY(d->CreateDepthStencilState(&z, &depth[i]));
    for (int j = 0; j < 2; j++)
      for (int k = 0; k < 2; k++) {
        D3D11_RASTERIZER_DESC rs = {};
        rs.CullMode = i ? D3D11_CULL_BACK : D3D11_CULL_NONE;
        rs.FillMode = j ? D3D11_FILL_WIREFRAME : D3D11_FILL_SOLID;
        rs.FrontCounterClockwise = k;
        rs.DepthClipEnable = TRUE;
        rs.MultisampleEnable = samples > 1;
        TRY(d->CreateRasterizerState(&rs, &raster[i][j][k]));
      }
  }
  ctx->IASetInputLayout(layout.Get());
  ctx->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
  ctx->VSSetShader(vs.Get(), nullptr, 0);
  ctx->PSSetShader(ps.Get(), nullptr, 0);
  ctx->VSSetConstantBuffers(0, 1, constants.GetAddressOf());
  ctx->PSSetConstantBuffers(0, 1, constants.GetAddressOf());
  return S_OK;
}

const char *mk3_open(void **out, int count, int *samples, int vendor,
                     char *name) {
  auto r = new (std::nothrow) Renderer;
  if (!r)
    return "D3D11 allocation failed";
  HRESULT hr = r->init(vendor, name);
  if (FAILED(hr)) {
    delete r;
    return failure(hr, "D3D11 hardware device or shader unavailable");
  }
  r->parts = new (std::nothrow) Part[count + 1];
  if (!r->parts) {
    delete r;
    return "D3D11 mesh table allocation failed";
  }
  // One shared white texture and sampler fill unassigned slots.
  UINT white = 0xffffffff;
  const char *e = mk3_map(r, count, 0, 1, 1, &white, 0, 0, 0);
  if (e) {
    delete r;
    return e;
  }
  for (int i = 0; i < count; i++)
    for (int j = 0; j < 5; j++) {
      r->parts[i].maps[j] = r->parts[count].maps[0];
      r->parts[i].samplers[j] = r->parts[count].samplers[0];
    }
  *out = r;
  *samples = r->samples;
  return nullptr;
}
void mk3_close(void *handle) { delete static_cast<Renderer *>(handle); }
void mk3_share_mesh(void *handle, int part, int source) {
  auto parts = static_cast<Renderer *>(handle)->parts;
  parts[part].vertices = parts[source].vertices;
  parts[part].indices = parts[source].indices;
  parts[part].count = parts[source].count;
}
void mk3_share_map(void *handle, int part, int slot, int source, int index) {
  auto parts = static_cast<Renderer *>(handle)->parts;
  parts[part].maps[slot] = parts[source].maps[index];
  parts[part].samplers[slot] = parts[source].samplers[index];
}
const char *mk3_mesh(void *handle, int part, const float *v, int n,
                     const int *idx, int length) {
  auto r = static_cast<Renderer *>(handle);
  auto &m = r->parts[part];
  D3D11_BUFFER_DESC b = {};
  b.ByteWidth = n * 64;
  b.BindFlags = D3D11_BIND_VERTEX_BUFFER;
  b.Usage = D3D11_USAGE_IMMUTABLE;
  D3D11_SUBRESOURCE_DATA data = {};
  data.pSysMem = v;
  HRESULT hr = r->d->CreateBuffer(&b, &data, &m.vertices);
  if (FAILED(hr))
    return failure(hr, "D3D11 vertex allocation failed");
  b.ByteWidth = length * 4;
  b.BindFlags = D3D11_BIND_INDEX_BUFFER;
  data.pSysMem = idx;
  hr = r->d->CreateBuffer(&b, &data, &m.indices);
  m.count = length;
  return FAILED(hr) ? failure(hr, "D3D11 index allocation failed") : nullptr;
}
const char *mk3_map(void *handle, int part, int slot, int w, int h,
                    const void *pixels, int u, int v, int linear) {
  auto r = static_cast<Renderer *>(handle);
  auto &m = r->parts[part];
  D3D11_TEXTURE2D_DESC t = {};
  t.Width = w;
  t.Height = h;
  t.ArraySize = t.SampleDesc.Count = 1;
  t.Format = slot == 0 || slot == 3 ? DXGI_FORMAT_R8G8B8A8_UNORM_SRGB
                                    : DXGI_FORMAT_R8G8B8A8_UNORM;
  t.BindFlags = D3D11_BIND_SHADER_RESOURCE | D3D11_BIND_RENDER_TARGET;
  t.MiscFlags = D3D11_RESOURCE_MISC_GENERATE_MIPS;
  ComPtr<ID3D11Texture2D> tex;
  HRESULT hr = r->d->CreateTexture2D(&t, nullptr, &tex);
  if (SUCCEEDED(hr))
    hr = r->d->CreateShaderResourceView(tex.Get(), nullptr, &m.maps[slot]);
  if (FAILED(hr))
    return failure(hr, "D3D11 texture allocation failed");
  r->ctx->UpdateSubresource(tex.Get(), 0, nullptr, pixels, w * 4, 0);
  if (w > 1 || h > 1)
    r->ctx->GenerateMips(m.maps[slot].Get());
  D3D11_TEXTURE_ADDRESS_MODE modes[] = {D3D11_TEXTURE_ADDRESS_WRAP,
                                        D3D11_TEXTURE_ADDRESS_CLAMP,
                                        D3D11_TEXTURE_ADDRESS_MIRROR};
  D3D11_SAMPLER_DESC s = {};
  s.AddressU = modes[u];
  s.AddressV = modes[v];
  s.AddressW = modes[0];
  s.MaxLOD = D3D11_FLOAT32_MAX;
  s.Filter =
      linear ? D3D11_FILTER_MIN_MAG_MIP_LINEAR : D3D11_FILTER_MIN_MAG_MIP_POINT;
  s.ComparisonFunc = D3D11_COMPARISON_NEVER;
  s.MaxAnisotropy = 1;
  hr = r->d->CreateSamplerState(&s, &m.samplers[slot]);
  return FAILED(hr) ? failure(hr, "D3D11 sampler allocation failed") : nullptr;
}
HRESULT Renderer::resize(int width, int height) {
  ctx->OMSetRenderTargets(0, nullptr, nullptr);
  rtv.Reset();
  dsv.Reset();
  color.Reset();
  resolve.Reset();
  staging.Reset();
  D3D11_TEXTURE2D_DESC t = {};
  t.Width = width;
  t.Height = height;
  t.MipLevels = t.ArraySize = 1;
  t.Format = DXGI_FORMAT_D32_FLOAT;
  t.SampleDesc.Count = samples;
  t.BindFlags = D3D11_BIND_DEPTH_STENCIL;
  ComPtr<ID3D11Texture2D> z;
  TRY(d->CreateTexture2D(&t, nullptr, &z));
  TRY(d->CreateDepthStencilView(z.Get(), nullptr, &dsv));
  t.Format = DXGI_FORMAT_B8G8R8A8_UNORM;
  t.BindFlags = D3D11_BIND_RENDER_TARGET;
  TRY(d->CreateTexture2D(&t, nullptr, &color));
  TRY(d->CreateRenderTargetView(color.Get(), nullptr, &rtv));
  t.SampleDesc.Count = 1;
  t.BindFlags = 0;
  if (samples > 1)
    TRY(d->CreateTexture2D(&t, nullptr, &resolve));
  t.Usage = D3D11_USAGE_STAGING;
  t.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
  TRY(d->CreateTexture2D(&t, nullptr, &staging));
  w = width;
  h = height;
  D3D11_VIEWPORT vp = {0, 0, (float)w, (float)h, 0, 1};
  ctx->RSSetViewports(1, &vp);
  ctx->OMSetRenderTargets(1, rtv.GetAddressOf(), dsv.Get());
  return S_OK;
}
const char *mk3_begin(void *handle, int w, int h, const float *clear) {
  auto r = static_cast<Renderer *>(handle);
  if (r->w != w || r->h != h) {
    HRESULT hr = r->resize(w, h);
    if (FAILED(hr))
      return failure(hr, "D3D11 target allocation failed");
  }
  if (r->frequency) {
    r->ctx->Begin(r->frequency.Get());
    r->ctx->End(r->start.Get());
  }
  r->ctx->ClearRenderTargetView(r->rtv.Get(), clear);
  r->ctx->ClearDepthStencilView(r->dsv.Get(), D3D11_CLEAR_DEPTH, 1, 0);
  return nullptr;
}
const char *mk3_draw(void *handle, int part, const float *q, int cull,
                     int blend, int wire) {
  auto r = static_cast<Renderer *>(handle);
  auto c = r->ctx.Get();
  auto &m = r->parts[part];
  c->UpdateSubresource(r->constants.Get(), 0, nullptr, q, 0, 0);
  c->RSSetState(r->raster[cull][wire][q[35] > 0].Get());
  c->OMSetBlendState(r->blend[blend].Get(), nullptr, ~0u);
  c->OMSetDepthStencilState(r->depth[blend].Get(), 0);
  UINT stride = 64, offset = 0;
  c->IASetVertexBuffers(0, 1, m.vertices.GetAddressOf(), &stride, &offset);
  c->IASetIndexBuffer(m.indices.Get(), DXGI_FORMAT_R32_UINT, 0);
  for (int i = 0; i < 5; i++) {
    c->PSSetShaderResources(i, 1, m.maps[i].GetAddressOf());
    c->PSSetSamplers(i, 1, m.samplers[i].GetAddressOf());
  }
  c->DrawIndexed(m.count, 0, 0);
  return nullptr;
}
const char *mk3_read(void *handle, void *pixels, int stride, double *timing) {
  auto r = static_cast<Renderer *>(handle);
  auto c = r->ctx.Get();
  if (r->samples > 1)
    c->ResolveSubresource(r->resolve.Get(), 0, r->color.Get(), 0,
                          DXGI_FORMAT_B8G8R8A8_UNORM);
  if (r->frequency)
    c->End(r->rendered.Get());
  c->CopyResource(r->staging.Get(),
                  r->samples > 1 ? r->resolve.Get() : r->color.Get());
  if (r->frequency) {
    c->End(r->copied.Get());
    c->End(r->frequency.Get());
  }
  D3D11_MAPPED_SUBRESOURCE map = {};
  HRESULT hr = c->Map(r->staging.Get(), 0, D3D11_MAP_READ, 0, &map);
  if (FAILED(hr))
    return failure(hr, "D3D11 readback failed");
  LARGE_INTEGER before, after, ticks;
  if (r->frequency)
    QueryPerformanceCounter(&before);
  for (int y = 0; y < r->h; y++)
    memcpy((char *)pixels + y * stride, (char *)map.pData + y * map.RowPitch,
           r->w * 4);
  c->Unmap(r->staging.Get(), 0);
  if (r->frequency) {
    QueryPerformanceCounter(&after);
    QueryPerformanceFrequency(&ticks);
    D3D11_QUERY_DATA_TIMESTAMP_DISJOINT clock{};
    UINT64 start, rendered, copied;
    timing[0] = timing[1] = -1;
    // Map waits for CopyResource, but the trailing timestamps may still be pending.
    const DWORD deadlineStart = GetTickCount();
    auto ready = [&](ID3D11Query *query, void *data, UINT size) {
      HRESULT status;
      while ((status = c->GetData(query, data, size, 0)) == S_FALSE) {
        if (GetTickCount() - deadlineStart >= 50)
          return false;
        SwitchToThread();
      }
      return status == S_OK;
    };
    if (ready(r->frequency.Get(), &clock, sizeof(clock)) && !clock.Disjoint &&
        clock.Frequency && ready(r->start.Get(), &start, sizeof(start)) &&
        ready(r->rendered.Get(), &rendered, sizeof(rendered)) &&
        ready(r->copied.Get(), &copied, sizeof(copied))) {
      timing[0] = (rendered - start) * 1000. / clock.Frequency;
      timing[1] = (copied - rendered) * 1000. / clock.Frequency +
                  (after.QuadPart - before.QuadPart) * 1000. / ticks.QuadPart;
    }
  }
  hr = r->d->GetDeviceRemovedReason();
  return FAILED(hr) ? failure(hr, "D3D11 device lost") : nullptr;
}
