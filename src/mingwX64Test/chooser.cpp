// MinGW: g++ -O2 -fno-rtti -fno-exceptions chooser.cpp -o chooser.exe $(sed -n 's/^linkerOpts = //p' ../nativeInterop/cinterop/win32.def)
#include "../nativeInterop/cinterop/win32.cpp"
#include <assert.h>

// Supply shell results without creating files or showing a dialog.
struct Selection : IShellItem {
    DWORD count = 4096, index = 0, fail = count;
    ULONG refs = 1;
    HRESULT GetCount(DWORD *out) { *out = count; return S_OK; }
    HRESULT GetItemAt(DWORD i, IShellItem **out) {
        assert(refs == 1);
        index = i;
        *out = this;
        AddRef();
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetDisplayName(SIGDN kind, PWSTR *out) override {
        assert(kind == SIGDN_FILESYSPATH);
        if (index == fail) return E_FAIL;
        *out = (PWSTR)CoTaskMemAlloc(512 * sizeof(wchar_t));
        if (!*out) return E_OUTOFMEMORY;
        swprintf(*out, 512, L"C:\\%0150lu\\%0150lu\\中文📄.txt", index, index);
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++refs; }
    ULONG STDMETHODCALLTYPE Release() override { return --refs; }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID, void **) override { return E_NOINTERFACE; }
    HRESULT STDMETHODCALLTYPE BindToHandler(IBindCtx *, REFGUID, REFIID, void **) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetParent(IShellItem **) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetAttributes(SFGAOF, SFGAOF *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE Compare(IShellItem *, SICHINTF, int *) override { return E_NOTIMPL; }
};

int main() {
    Selection items;
    char **paths = chosenPaths(&items);
    assert(paths && items.refs == 1 && !paths[items.count]);
    for (DWORD i = 0; i < items.count; ++i) {
        char expected[512];
        snprintf(expected, sizeof expected, "C:\\%0150lu\\%0150lu\\中文📄.txt", i, i);
        assert(strcmp(paths[i], expected) == 0);
    }
    marki_dispose_paths(paths);
    items.fail = 2048;
    assert(!chosenPaths(&items) && items.refs == 1);
    items.count = 0;
    assert(!chosenPaths(&items));
}
