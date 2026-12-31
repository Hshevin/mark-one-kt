"""Run a local PowerShell probe on an interactive Windows desktop via OpenSSH.

Pre-stage binaries in C:/tmp/marki-<suffix>. The probe runs there and must
bound its own child processes. Throw on failure, including nonzero native exits.
Only the transient task, wrapper and captured output are removed.
Example: python3 windows-session.py user@host marki-abc probe.ps1 -i ~/.ssh/id_ed25519
"""
import argparse
import base64
from pathlib import Path
import re
import secrets
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host")
    parser.add_argument("directory", help="existing directory name under C:/tmp")
    parser.add_argument("probe", type=Path)
    parser.add_argument("-i", "--identity")
    parser.add_argument("--session", type=int, default=1)
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()
    if not re.fullmatch(r"marki-[a-zA-Z0-9-]+", args.directory):
        parser.error("expected marki-<suffix> without path separators")
    if args.session < 1 or args.timeout < 1:
        parser.error("session and timeout must be positive")
    options = ["-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes"]
    if args.identity:
        options += ["-o", "IdentitiesOnly=yes", "-i", args.identity]
    root = "C:/tmp/" + args.directory
    name = args.directory + "-" + secrets.token_hex(6)
    wrapper = f"""
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$env:TEMP = $env:TMP = $PSScriptRoot
try {{
    $session = (Get-Process -Id $PID).SessionId
    "session=$session" | Out-File {name}.log -Encoding utf8
    if ($session -ne {args.session}) {{ throw 'Wrong interactive session' }}
    & {{
{args.probe.read_text(encoding='utf-8-sig')}
    }} *>&1 | Out-File {name}.log -Encoding utf8 -Append -Width 4096
    exit 0
}} catch {{
    $_ | Out-String | Out-File {name}.log -Encoding utf8 -Append
    exit 1
}}
"""
    control = f"""
$ProgressPreference = "SilentlyContinue"
$ErrorActionPreference = 'Stop'
Set-Location '{root}'
$n = '{name}'
$registered = $false
try {{
    $action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File $pwd\\$n.ps1" -WorkingDirectory $pwd.Path
    $principal = New-ScheduledTaskPrincipal -UserId ([Security.Principal.WindowsIdentity]::GetCurrent().Name) -LogonType Interactive
    $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit (New-TimeSpan -Seconds {args.timeout})
    Register-ScheduledTask -TaskName $n -Action $action -Principal $principal -Settings $settings | Out-Null
    $registered = $true
    Start-ScheduledTask -TaskName $n
    $end = (Get-Date).AddSeconds({args.timeout}+10)
    do {{
        Start-Sleep -Milliseconds 400
        if ((Get-Date) -gt $end) {{ Stop-ScheduledTask -TaskName $n; throw 'Timeout' }}
        $info = Get-ScheduledTaskInfo -TaskName $n
    }} while ($info.LastRunTime.Year -lt 2000 -or (Get-ScheduledTask -TaskName $n).State -in 'Running','Queued')
    if (!(Test-Path "$n.log")) {{ throw "Missing probe log, task result $($info.LastTaskResult)" }}
    [Console]::Write([Convert]::ToBase64String([IO.File]::ReadAllBytes("$pwd\\$n.log")))
    if ($info.LastTaskResult -ne 0) {{ exit 1 }}
    exit 0
}} finally {{
    if ($registered) {{ Unregister-ScheduledTask -TaskName $n -Confirm:$false }}
    Remove-Item "$n.ps1","$n.log" -ErrorAction SilentlyContinue
}}
"""
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / (name + ".ps1")
        path.write_text(wrapper, encoding="utf-8-sig")
        subprocess.run(["scp", *options, str(path), f"{args.host}:{root}/"], check=True)
    encoded = base64.b64encode(control.encode("utf-16le")).decode()
    result = subprocess.run(["ssh", *options, args.host, "powershell.exe", "-NoProfile",
                             "-NonInteractive", "-EncodedCommand", encoded], stdout=subprocess.PIPE)
    print(base64.b64decode(result.stdout).decode("utf-8-sig"), end="")
    raise SystemExit(result.returncode)


if __name__ == "__main__":
    main()
