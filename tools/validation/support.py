"""Portable evidence files and machine identification. No non-standard Python dependencies."""

import datetime
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import subprocess
import sys
import time

BASE = "8b6d69c1af776b1b24c5153f9ba6275e4266634b"
TARGETS = {"macosArm64": "macos_arm64", "linuxX64": "linux_x64", "mingwX64": "mingw_x64"}


def now():
    return datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds")


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + "\n", encoding="utf-8")


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def directory(path):
    path = path.resolve()
    path.mkdir(parents=True, exist_ok=False)
    return path


def capture(command, cwd, log, env=None, timeout=180):
    command = list(map(str, command))
    record = {"command": command, "cwd": str(cwd), "utc": now(), "log": log.name}
    if hasattr(os, "getloadavg"):
        record["load_1m"] = os.getloadavg()[0]
    start = time.monotonic()
    with log.open("wb") as output:
        try:
            result = subprocess.run(command, cwd=cwd, env=env, stdout=output, stderr=subprocess.STDOUT,
                                    timeout=timeout)
            record["exit"] = result.returncode
        except (OSError, subprocess.TimeoutExpired) as exc:
            record["exit"] = None
            record["error"] = str(exc)
            output.write(str(exc).encode("utf-8"))
    record["seconds"] = round(time.monotonic() - start, 3)
    return record


def query(*command):
    try:
        return subprocess.check_output(command, text=True, stderr=subprocess.DEVNULL, timeout=10).strip()
    except (OSError, subprocess.SubprocessError):
        return ""


def native_target():
    arch = platform.machine().lower()
    if sys.platform == "darwin" and arch == "arm64":
        return "macosArm64"
    if arch in ("amd64", "x86_64"):
        return {"linux": "linuxX64", "win32": "mingwX64"}.get(sys.platform)
    return None


def machine():
    info = {"system": platform.system(), "release": platform.release(), "arch": platform.machine(),
            "cpus": os.cpu_count(), "python": platform.python_version()}
    hints = []
    if sys.platform == "darwin":
        info.update(os=query("sw_vers", "-productVersion"), build=query("sw_vers", "-buildVersion"),
                    model=query("sysctl", "-n", "hw.model"), cpu=query("sysctl", "-n", "machdep.cpu.brand_string"),
                    ram=query("sysctl", "-n", "hw.memsize"))
        if query("sysctl", "-n", "kern.hv_vmm_present") == "1":
            hints.append("hypervisor")
    elif sys.platform == "win32":
        import ctypes
        import winreg

        ram_kib = ctypes.c_ulonglong()
        if ctypes.windll.kernel32.GetPhysicallyInstalledSystemMemory(ctypes.byref(ram_kib)):
            info["ram"] = ram_kib.value * 1024

        def value(key, field):
            try:
                with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, "HARDWARE\\DESCRIPTION\\System\\" + key) as reg:
                    return winreg.QueryValueEx(reg, field)[0]
            except OSError:
                return ""

        info.update(os=platform.version(), model=value("BIOS", "SystemProductName"),
                    vendor=value("BIOS", "SystemManufacturer"), cpu=value("CentralProcessor\\0", "ProcessorNameString"))
        if os.environ.get("PROCESSOR_ARCHITEW6432", "").upper() == "ARM64":
            hints.append("emulated")
        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, "Software\\Wine"):
                hints.append("Wine")
        except OSError:
            pass
    elif sys.platform == "linux":
        def contents(path):
            try:
                return Path(path).read_text(encoding="utf-8", errors="replace").strip()
            except OSError:
                return ""

        release = contents("/etc/os-release")
        cpu = contents("/proc/cpuinfo")
        info.update(os=next((s[12:].strip('"') for s in release.splitlines() if s.startswith("PRETTY_NAME=")),
                            platform.version()),
                    model=contents("/sys/class/dmi/id/product_name"), vendor=contents("/sys/class/dmi/id/sys_vendor"),
                    cpu=next((s.split(":", 1)[1].strip() for s in cpu.splitlines() if s.startswith("model name")),
                             platform.machine()),
                    ram=os.sysconf("SC_PHYS_PAGES") * os.sysconf("SC_PAGE_SIZE"),
                    desktop={key: os.getenv(key) for key in ("XDG_SESSION_TYPE", "GDK_BACKEND", "GDK_SCALE",
                                                               "GDK_DPI_SCALE", "WAYLAND_DISPLAY", "DISPLAY")})
        virt = query("systemd-detect-virt")
        if virt and virt != "none":
            hints.append(virt)
        if "hypervisor" in cpu or Path("/.dockerenv").exists() or Path("/run/.containerenv").exists():
            hints.append("virtualized")
        if "arm64" in platform.release() and platform.machine() == "x86_64":
            hints.append("translated x64")
        if Path("/proc/sys/fs/binfmt_misc/rosetta").exists():
            hints.append("Rosetta")
        display = os.getenv("DISPLAY", "").split(".")[0]
        if display and any(display in contents(p).split("\0") for p in Path("/proc").glob("[0-9]*/cmdline")
                           if contents(p.with_name("comm")) == "Xvfb"):
            hints.append("Xvfb")
    if re.search(r"virtual|qemu|vmware|parallels|kvm|xen|microsoft-standard-wsl",
                 " ".join(str(info.get(k, "")) for k in ("model", "vendor", "release")), re.I):
        hints.append("virtual hardware")
    if os.environ.get("WINEPREFIX") or os.environ.get("WINELOADERNOEXEC"):
        hints.append("Wine environment")
    info["virtualization_hints"] = hints
    return info
