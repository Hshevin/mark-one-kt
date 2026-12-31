// Build for x64 with MinGW and -ldbghelp -lole32 -loleaut32.
// Run in an isolated working directory containing the debug Consumer.exe.
// Usage: windows-consumer.exe <runs-per-group>. Dumps contain private process data.
#include <windows.h>
#include <dbghelp.h>
#include <cstdio>
#include <cstdlib>
#include <initializer_list>

struct Client {
    DWORD pid;
    HANDLE process;
    bool rootRead = false;
    bool childRead = false;
};

// The Kotlin/Native MinGW headers omit UIA client interfaces. Same SDK vtable
// slots as Automation.kt, counting the three inherited IUnknown methods.
template<class... T> static HRESULT call(IUnknown *object, int slot, T... args) {
    using Method = HRESULT(WINAPI *)(IUnknown *, T...);
    auto methods = *reinterpret_cast<Method **>(object);
    return methods[slot](object, args...);
}

static bool readName(IUnknown *element) {
    BSTR name = nullptr;
    const HRESULT result = call(element, 23, &name);
    SysFreeString(name);
    return SUCCEEDED(result);
}

static DWORD WINAPI observe(void *arg) {
    auto &client = *static_cast<Client *>(arg);
    if (FAILED(CoInitializeEx(nullptr, COINIT_MULTITHREADED))) return 1;
    GUID cls, id;
    IIDFromString(L"{ff48dba4-60ef-4201-aa87-54103eef594e}", &cls);
    IIDFromString(L"{30cbe57d-d9d0-452a-ab13-7ac5ac4825ee}", &id);
    IUnknown *automation = nullptr, *root = nullptr, *condition = nullptr, *walker = nullptr, *child = nullptr;
    HRESULT result = CoCreateInstance(cls, nullptr, CLSCTX_INPROC_SERVER, id, reinterpret_cast<void **>(&automation));
    if (SUCCEEDED(result)) {
        while (WaitForSingleObject(client.process, 3) == WAIT_TIMEOUT) {
            HWND window = FindWindowW(L"io.github.hshevin.marki.consumer", L"MarkI consumer");
            DWORD pid = 0;
            if (!window || !GetWindowThreadProcessId(window, &pid) || pid != client.pid || !IsWindowVisible(window))
                continue;
            if (!root) call(automation, 6, window, &root);
            if (!root) continue;
            client.rootRead |= readName(root);
            if (!condition) call(automation, 21, &condition);
            if (condition && !walker) call(automation, 13, condition, &walker);
            if (walker && !child) call(walker, 4, root, &child);
            if (child) client.childRead |= readName(child);
        }
        // Deliberately retain client references across the provider's WM_DESTROY.
        for (auto object : {child, walker, condition, root, automation}) if (object) object->Release();
    }
    CoUninitialize();
    return FAILED(result);
}

static bool dump(const PROCESS_INFORMATION &process, DEBUG_EVENT &event, int run) {
    auto &record = event.u.Exception.ExceptionRecord;
    char path[96];
    snprintf(path, sizeof(path), "consumer-%lu-%d-%08lx.dmp", process.dwProcessId, run, record.ExceptionCode);
    HANDLE thread = OpenThread(THREAD_GET_CONTEXT, FALSE, event.dwThreadId);
    if (!thread) return false;
    CONTEXT context = {};
    context.ContextFlags = CONTEXT_ALL;
    BOOL captured = GetThreadContext(thread, &context);
    CloseHandle(thread);
    if (!captured) return false;
    HANDLE file = CreateFileA(path, GENERIC_WRITE, 0, nullptr, CREATE_NEW, 0, nullptr);
    if (file == INVALID_HANDLE_VALUE) return false;
    EXCEPTION_POINTERS pointers = {&record, &context};
    MINIDUMP_EXCEPTION_INFORMATION info = {event.dwThreadId, &pointers, FALSE};
    BOOL ok = MiniDumpWriteDump(process.hProcess, process.dwProcessId, file, MiniDumpWithFullMemory,
                                &info, nullptr, nullptr);
    CloseHandle(file);
    printf("dump=%s complete=%d\n", path, ok);
    return ok != FALSE;
}

static int group(int count, bool uia) {
    int failures = 0, connections = 0, dumps = 0;
    for (int i = 1; i <= count; ++i) {
        LASTINPUTINFO input = {};
        input.cbSize = sizeof(input);
        if (!GetLastInputInfo(&input) || GetTickCount() - input.dwTime < 20000) {
            puts("desktop busy");
            return 2;
        }
        PROCESS_INFORMATION process = {};
        STARTUPINFOA start = {};
        start.cb = sizeof(start);
        char command[] = "Consumer.exe";
        if (!CreateProcessA(".\\Consumer.exe", command, nullptr, nullptr, FALSE,
                            DEBUG_ONLY_THIS_PROCESS | CREATE_NO_WINDOW, nullptr, nullptr, &start, &process)) return 3;
        Client client{process.dwProcessId, process.hProcess};
        HANDLE reader = uia ? CreateThread(nullptr, 0, observe, &client, 0, nullptr) : nullptr;
        bool done = false, captured = false;
        DEBUG_EVENT event;
        while (!done && WaitForDebugEvent(&event, 12000)) {
            DWORD status = DBG_CONTINUE;
            switch (event.dwDebugEventCode) {
                case CREATE_PROCESS_DEBUG_EVENT:
                    if (event.u.CreateProcessInfo.hFile) CloseHandle(event.u.CreateProcessInfo.hFile);
                    break;
                case LOAD_DLL_DEBUG_EVENT:
                    if (event.u.LoadDll.hFile) CloseHandle(event.u.LoadDll.hFile);
                    break;
                case EXIT_PROCESS_DEBUG_EVENT:
                    done = true;
                    if (event.u.ExitProcess.dwExitCode) {
                        ++failures;
                        printf("uia=%d failed=%d exit=%08lx\n", uia, i, event.u.ExitProcess.dwExitCode);
                    }
                    break;
                case EXCEPTION_DEBUG_EVENT: {
                    DWORD code = event.u.Exception.ExceptionRecord.ExceptionCode;
                    if (code == EXCEPTION_BREAKPOINT) break;
                    status = DBG_EXCEPTION_NOT_HANDLED;
                    // Preserve the fault before Windows wraps it in a callback exception.
                    if (!captured && dumps < 2 && (code == EXCEPTION_ACCESS_VIOLATION || code == 0xc000041d ||
                                                   code == 0xc0000374 || !event.u.Exception.dwFirstChance)) {
                        captured = dump(process, event, i);
                        if (captured) ++dumps;
                        else printf("dump failed run=%d\n", i);
                    }
                    break;
                }
            }
            if (!ContinueDebugEvent(event.dwProcessId, event.dwThreadId, status)) break;
        }
        // On debugger failure exit with the child still attached (kill-on-exit).
        if (!done || (uia && !reader)) ExitProcess(4);
        if (reader) {
            if (WaitForSingleObject(reader, 12000) != WAIT_OBJECT_0) ExitProcess(5);
            CloseHandle(reader);
            if (client.rootRead && client.childRead) ++connections;
        }
        CloseHandle(process.hThread);
        CloseHandle(process.hProcess);
        if (!(i % 10) || i == count)
            printf("uia=%d runs=%d failures=%d connected=%d dumps=%d\n", uia, i, failures, connections, dumps);
    }
    return failures || (uia && connections != count);
}

int main(int argc, char **argv) {
    setbuf(stdout, nullptr);
    char *end = nullptr;
    long count = argc == 2 ? strtol(argv[1], &end, 10) : 0;
    if (count <= 0 || count > 10000 || *end) return 2;
    int plain = group((int)count, false);
    if (plain > 1) return plain;
    int observed = group((int)count, true);
    return observed ? observed : plain;
}
