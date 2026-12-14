#!/usr/bin/env python3
"""Fake OpenAI-compatible server for manual tests.

Usage: fake-openai-server.py <port> <request-log-file>
GET /v1/models lists "fake-model". POST /v1/chat/completions streams a get_current_time
tool call when the last message is from the user, otherwise echoes the tool result as text.
Each request is logged as one JSON line, with the Authorization header in "_authorization".
"""
import json, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
LOG = sys.argv[2]
def sse(w, obj):
    w.write(b"data: " + json.dumps(obj).encode() + b"\n\n"); w.flush()
class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        body = json.dumps({"data": [{"id": "fake-model"}]}).encode()
        self.send_response(200); self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_POST(self):
        req = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        req["_authorization"] = self.headers.get("Authorization")
        with open(LOG, "a") as f: f.write(json.dumps(req) + "\n")
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        last = req["messages"][-1]
        if last["role"] == "user":
            sse(self.wfile, {"choices": [{"delta": {"tool_calls": [{"index": 0, "id": "call_1", "type": "function",
                "function": {"name": "get_current_time", "arguments": ""}}]}}]})
            sse(self.wfile, {"choices": [{"delta": {"tool_calls": [{"index": 0, "function": {"arguments": "{\"timezone\":\"UTC\"}"}}]}, "finish_reason": "tool_calls"}]})
        else:
            for part in ["It is ", "now ", last["content"], "."]:
                sse(self.wfile, {"choices": [{"delta": {"content": part}}]})
            sse(self.wfile, {"choices": [{"delta": {}, "finish_reason": "stop"}]})
        self.wfile.write(b"data: [DONE]\n\n")
ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), H).serve_forever()
