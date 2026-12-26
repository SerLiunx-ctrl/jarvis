"""本机 Webhook 验签示例，使用应用订阅时返回的独立密钥。"""

import hashlib
import hmac
import json
import os
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

SIGNING_KEY = os.environ["JARVIS_WEBHOOK_SIGNING_KEY"].encode()
if not SIGNING_KEY:
    raise ValueError("缺少订阅密钥")
seen = set()


class Receiver(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/events":
            return self.send_error(404)
        stamp = self.headers.get("X-Jarvis-Timestamp", "")
        signature = self.headers.get("X-Jarvis-Signature", "")
        if (not stamp.isascii() or not stamp.isdigit() or len(stamp) > 12 or
                abs(time.time() - int(stamp)) > 300 or not signature.isascii()):
            return self.send_error(401)
        length = self.headers.get("Content-Length", "")
        if not length.isdecimal() or len(length) > 5 or not 0 < int(length) <= 65536:
            return self.send_error(400)
        body = self.rfile.read(int(length))
        expected = "sha256=" + hmac.new(SIGNING_KEY, stamp.encode() + b"." + body, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(signature, expected):
            return self.send_error(401)
        event = json.loads(body)
        if event["eventId"] not in seen:
            print(event["eventId"], event["event"], event["knowledgeBaseId"], flush=True)
            seen.add(event["eventId"])
        self.send_response(204)
        self.end_headers()


if __name__ == "__main__":
    with HTTPServer(("127.0.0.1", 8765), Receiver) as server:
        server.serve_forever()
