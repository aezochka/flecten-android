"""Test the packaged agent against a loopback streaming provider in a fresh project."""
import argparse
import http.server
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import threading
import zipfile


class Provider(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        assert self.path == "/v1/chat/completions" and body["stream"]
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        if any(m["role"] == "tool" for m in body["messages"]):
            frames = [({"role": "assistant", "content": "<summary>Saved sample.txt</summary>"}, None), ({}, "stop")]
        else:
            args = {"path": "sample.txt", "content": "Привет из Flecten!"}
            call = {"index": 0, "id": "call_write", "type": "function",
                    "function": {"name": "write", "arguments": json.dumps(args)}}
            frames = [({"role": "assistant", "tool_calls": [call]}, None), ({}, "tool_calls")]
        for delta, reason in frames:
            frame = {"id": "fixture", "model": "fixture", "object": "chat.completion.chunk",
                     "choices": [{"index": 0, "delta": delta, "finish_reason": reason}]}
            self.wfile.write(("data: " + json.dumps(frame) + "\n\n").encode())
        self.wfile.write(b"data: [DONE]\n\n")


def exercise(proc):
    def command(kind, **kwargs):
        print(json.dumps(dict(type=kind, requestId=kind, **kwargs)), file=proc.stdin, flush=True)
        for line in proc.stdout:
            event = json.loads(line)
            if event["type"] in ["error", "approval.requested"]:
                raise RuntimeError(str(event)[:300])
            if event["type"] == "session.finished" and kind == "run":
                return event
            if event.get("requestId") == kind:
                assert event["ok"], str(event)[:300]
                return event
        raise RuntimeError("Unexpected EOF")
    try:
        command("trust.accept")
        command("run", prompt="Create sample.txt with the text Привет из Flecten!")
        assert command("files.read", path="sample.txt")["file"]["text"] == "Привет из Flecten!"
        assert command("files.git", action="status")["git"]["repository"]
        command("files.git", action="stage", path="sample.txt")
        command("files.git", action="commit", message="Test mobile agent")
        assert not command("files.git", action="status")["git"]["entries"]
        print("Streaming, file creation, readback, staging and commit passed.")
    finally:
        proc.stdin.close()
        try:
            proc.wait(timeout=30)
        except subprocess.TimeoutExpired:
            proc.kill()


def check(folder, options, port):
    root = Path(folder)
    (root / "profile").mkdir()
    (root / "project").mkdir()
    with zipfile.ZipFile(options.apk) as apk:
        apk.extract("assets/runtime.zip", root)
        with zipfile.ZipFile(root / "assets/runtime.zip") as runtime:
            runtime.extractall(root)
        if options.serial:
            for name in ("bun", "git"):
                dest = root / name
                dest.write_bytes(apk.read(f"lib/{options.abi}/lib{name}.so"))
                dest.chmod(0o755)
    config = dict(useDefaults=False, provider="fixture", model="fixture",
                  conversation=dict(enabled=False), onboarding=dict(completed=True),
                  providers={"fixture": dict(protocol="openai-chat", baseUrl=f"http://127.0.0.1:{port}/v1",
                                             models={"fixture": dict(context=131072, output=4096, tools=True)})},
                  permissions=dict(write="allow", read="allow"), catalog=dict(autoRefresh=False, ttlMs=43200000))
    (root / "profile/flecten.config.json").write_text(json.dumps(config))
    script = """
set -e
export PATH="$PWD:$PATH" HOME="$PWD" TMPDIR="$PWD" FLECTEN_CWD="$PWD/project" FLECTEN_PROFILE="$PWD/profile"
export FLECTEN_PROMPTS_DIR="$PWD/prompts" FLECTEN_SECRET_BACKEND=file FLECTEN_ANDROID=1 DO_NOT_TRACK=1
git -C project init --template= -b main -q
git -C project config user.name "Mobile Test"
git -C project config user.email "fixture@example.invalid"
exec bun run agent.js
"""
    pipes = dict(stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    if not options.serial:
        return exercise(subprocess.Popen(["sh", "-c", script], cwd=root,
                                         env={"PATH": os.environ["PATH"]}, **pipes))
    adb = ["adb", "-s", options.serial]
    remote = "/data/local/tmp/" + root.name
    endpoint = "tcp:" + str(port)
    (root / "test.sh").write_text(script)
    subprocess.run(adb + ["reverse", "--no-rebind", endpoint, endpoint], check=True)
    try:
        subprocess.run(adb + ["push", folder, remote], check=True)
        exercise(subprocess.Popen(adb + ["shell", "-T", f"cd {remote} && sh test.sh"], **pipes))
    finally:
        subprocess.run(adb + ["reverse", "--remove", endpoint])
        subprocess.run(adb + ["shell", "rm", "-rf", remote])


parser = argparse.ArgumentParser()
parser.add_argument("apk")
parser.add_argument("--serial")
parser.add_argument("--abi", default="x86_64", choices=["x86_64", "arm64-v8a"])
with tempfile.TemporaryDirectory(prefix="flecten-smoke-") as directory:
    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Provider) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        check(directory, parser.parse_args(), server.server_port)
