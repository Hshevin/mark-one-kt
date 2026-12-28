"""Run the WebConsumer policy probe on an isolated machine with a locally trusted test certificate."""
import http.server
import socket
import ssl
import subprocess
import sys
import threading


class Probe(http.server.BaseHTTPRequestHandler):
    visits = []

    def do_GET(self):
        host = self.headers.get("Host")
        self.visits.append((host, self.path, "Cookie" in self.headers))
        print("Request", self.visits[-1], flush=True)
        if self.path == "/redirect":
            self.send_response(302)
            self.send_header("Location", "https://outside.marki.test/unexpected-redirect")
            self.end_headers()
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        if self.path == "/download":
            self.send_header("Content-Disposition", 'attachment; filename="denied.html"')
        self.send_header("Set-Cookie", "probe=one; Secure; Path=/")
        self.end_headers()
        self.wfile.write(b"""<!doctype html><title>Allowed</title><h1>Remote document</h1>
            <script>document.title = 'script'; fetch('/unexpected-script')</script>
            <link rel="stylesheet" href="/unexpected-css"><img src="/unexpected-image">
            <iframe src="https://outside.marki.test/unexpected-frame"></iframe>
            <img src="https://outside.marki.test/unexpected-foreign">""")

    def do_POST(self):
        self.do_GET()


def main(executable, certificate, private_key):
    for host in ("web.marki.test", "outside.marki.test"):
        if {r[4][0] for r in socket.getaddrinfo(host, 443)} != {"127.0.0.1"}:
            raise SystemExit(f"Loopback mapping required for {host}")
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(certificate, private_key)
    with http.server.ThreadingHTTPServer(("127.0.0.1", 443), Probe) as server:
        server.socket = context.wrap_socket(server.socket, server_side=True)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            status = subprocess.run([executable, "--policy-check"], timeout=100).returncode
        finally:
            server.shutdown()
            thread.join()
    expected = [("web.marki.test", p, False) for p in ("/document", "/redirect", "/download")]
    if status or Probe.visits != expected:
        raise SystemExit(f"Policy check failed, exit {status}, requests {Probe.visits}")
    print("Only the three approved top-level requests arrived")


if __name__ == "__main__":
    main(*sys.argv[1:])
