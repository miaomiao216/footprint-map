#!/usr/bin/env python3
"""足迹地图更新源静态服务器：支持 Range 断点续传 + HTTP/1.1 keep-alive。
替代 python -m http.server（不支持 Range，断了只能从头下）。
用法: update_server.py [port] [directory]"""
import os, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlparse

ROOT = os.path.abspath(sys.argv[2] if len(sys.argv) > 2 else '.')
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 18080

TYPES = {'.apk': 'application/vnd.android.package-archive',
         '.json': 'application/json', '.html': 'text/html; charset=utf-8',
         '.js': 'text/javascript', '.css': 'text/css', '.png': 'image/png',
         '.fpd': 'application/octet-stream'}


class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    server_version = 'FootprintUpdate/1.0'

    def log_message(self, fmt, *args):
        sys.stderr.write('%s %s\n' % (self.address_string(), fmt % args))

    def do_HEAD(self):
        self.handle_req(head_only=True)

    def do_GET(self):
        self.handle_req(head_only=False)

    def handle_req(self, head_only):
        path = unquote(urlparse(self.path).path)
        if path.endswith('/'):
            path += 'index.html'
        full = os.path.normpath(os.path.join(ROOT, path.lstrip('/')))
        if not full.startswith(ROOT) or not os.path.isfile(full):
            body = b'not found'
            self.send_response(404)
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            if not head_only:
                self.wfile.write(body)
            return
        size = os.path.getsize(full)
        start, end = 0, size - 1
        status = 200
        rng = self.headers.get('Range', '')
        if rng.startswith('bytes='):
            try:
                a, _, b = rng[6:].partition('-')
                if a:
                    start = int(a)
                    if b:
                        end = min(int(b), size - 1)
                elif b:  # suffix
                    start = max(0, size - int(b))
                if start >= size:
                    self.send_response(416)
                    self.send_header('Content-Range', 'bytes */%d' % size)
                    self.send_header('Content-Length', '0')
                    self.end_headers()
                    return
                status = 206
            except ValueError:
                start, end, status = 0, size - 1, 200
        length = end - start + 1
        self.send_response(status)
        self.send_header('Content-Type',
                         TYPES.get(os.path.splitext(full)[1].lower(),
                                   'application/octet-stream'))
        self.send_header('Accept-Ranges', 'bytes')
        self.send_header('Content-Length', str(length))
        if status == 206:
            self.send_header('Content-Range',
                             'bytes %d-%d/%d' % (start, end, size))
        if full.endswith('version.json'):
            self.send_header('Cache-Control', 'no-cache')
        self.end_headers()
        if head_only:
            return
        with open(full, 'rb') as f:
            f.seek(start)
            remain = length
            while remain > 0:
                chunk = f.read(min(262144, remain))
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except (BrokenPipeError, ConnectionResetError):
                    return
                remain -= len(chunk)


if __name__ == '__main__':
    ThreadingHTTPServer(('127.0.0.1', PORT), Handler).serve_forever()
