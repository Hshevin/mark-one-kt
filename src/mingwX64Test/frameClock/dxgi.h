#pragma once

// Test-only DXGI replacement for the standalone Win32 frame-source test. Two adapters
// expose one output each. The selected output belongs to the factory's original binding.
using HMONITOR = const char *;
static constexpr char firstMonitor[] = "first", secondMonitor[] = "second";
static HMONITOR lastWait, failedMonitor;
static int liveObjects;

template<class T> struct Resource {
    Resource() { ++liveObjects; }
    void Release() { --liveObjects; delete static_cast<T *>(this); }
};

struct DXGI_OUTPUT_DESC { bool AttachedToDesktop; HMONITOR Monitor; };

struct IDXGIOutput : Resource<IDXGIOutput> {
    HMONITOR monitor;
    explicit IDXGIOutput(HMONITOR m) : monitor(m) {}
    int GetDesc(DXGI_OUTPUT_DESC *desc) { *desc = {true, monitor}; return 0; }
    int WaitForVBlank() { lastWait = monitor; return monitor == failedMonitor ? -1 : 0; }
};

struct IDXGIAdapter1 : Resource<IDXGIAdapter1> {
    HMONITOR monitor;
    explicit IDXGIAdapter1(HMONITOR m) : monitor(m) {}
    int EnumOutputs(UINT index, IDXGIOutput **out) {
        if (index != 0) return -1;
        *out = new IDXGIOutput(monitor);
        return 0;
    }
};

struct IDXGIFactory1 : Resource<IDXGIFactory1> {
    bool IsCurrent() { return true; }
    int EnumAdapters1(UINT index, IDXGIAdapter1 **out) {
        if (index > 1) return -1;
        *out = new IDXGIAdapter1(index == 0 ? firstMonitor : secondMonitor);
        return 0;
    }
};

static int CreateDXGIFactory1(int, void **out) {
    *out = new IDXGIFactory1;
    return 0;
}
