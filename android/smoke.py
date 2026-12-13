import hashlib, json, os, pathlib, shutil, subprocess, tempfile, zipfile

with tempfile.TemporaryDirectory() as temp:
    root = pathlib.Path(temp)
    project = root / "Project"
    project.mkdir()
    sample = project / "sample.txt"
    sample.write_text("before")
    profile = root / "profile"
    profile.mkdir()
    with zipfile.ZipFile(os.environ["APK"]) as apk:
        apk.extract("assets/runtime.zip", root)
        with zipfile.ZipFile(root / "assets/runtime.zip") as runtime:
            runtime.extractall(root)
    env = dict(PATH=os.environ["PATH"], HOME=temp, TMPDIR=temp, FLECTEN_CWD=str(project), FLECTEN_PROFILE=str(profile),
               FLECTEN_SECRET_BACKEND="file", FLECTEN_PROJECTLESS="0", FLECTEN_PROMPTS_DIR=str(root / "prompts"),
               FLECTEN_ANDROID="1", DO_NOT_TRACK="1")
    bun = root / "libbun.so"
    bun.symlink_to(shutil.which("bun"))
    proc = subprocess.Popen([bun, "run", root / "agent.js"], cwd=root, env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    def request(name, **kwargs):
        print(json.dumps(dict(type=name, requestId=name, **kwargs)), file=proc.stdin, flush=True)
        for line in proc.stdout:
            event = json.loads(line)
            if event["type"] == "error":
                raise RuntimeError(event)
            if event.get("requestId") == name:
                print(name, event.get("ok"))
                assert event["ok"], str(event)[:200]
                return event
        raise RuntimeError("Unexpected EOF")
    try:
        request("trust.accept")
        request("files.list")
        file = request("files.read", path=sample.name)["file"]
        assert file["hash"] == hashlib.sha256(b"before").hexdigest()
        request("files.write", path=sample.name, text="Проверка", expectedHash=file["hash"])
        assert sample.read_text() == "Проверка"
        request("sessions.list")
    finally:
        proc.stdin.close()
        proc.wait(timeout=10)
