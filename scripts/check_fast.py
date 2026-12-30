#!/usr/bin/env python3
import json
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVICE_PATTERN = re.compile(r"^app/src/main/java/com/cnife/listenreader/service/.+\.kt$")
JS_PATTERN = re.compile(r"^(app/src/main/assets/extract/.+\.js|scripts/.+\.mjs)$")
PYTHON_PATTERN = re.compile(r"^scripts/.+\.py$")
CONFLICT_PATTERN = re.compile(r"^(?:<<<<<<<|>>>>>>>)(?: |$)|^=======(?: |$)")
SECRET_PATTERN = re.compile(r"sk-[A-Za-z0-9]{20,}")
SNAPSHOT_TEST = "app/src/test/java/com/cnife/listenreader/ui/UiSnapshotTest.kt"
SNAPSHOT_DOC = "docs/agents/verification.md"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def staged_paths():
    output = git("diff", "--cached", "--name-only", "--diff-filter=ACMR").decode()
    return [line for line in output.splitlines() if line]


def tree_paths():
    output = git("ls-files", "--cached", "--others", "--exclude-standard").decode()
    return [line for line in output.splitlines() if line and (ROOT / line).is_file()]


def load(path, staged):
    if staged:
        try:
            return subprocess.check_output(["git", "show", f":{path}"], cwd=ROOT)
        except subprocess.CalledProcessError:
            return b""
    target = ROOT / path
    return target.read_bytes() if target.is_file() else b""


def decode(data):
    if b"\0" in data:
        return None
    return data.decode("utf-8", errors="replace")


def strip_comments(text):
    text = re.sub(r"/\*.*?\*/", lambda match: "\n" * match.group(0).count("\n"), text, flags=re.S)
    return "\n".join(line.split("//", 1)[0] for line in text.split("\n"))


def check_conflicts(files, failures):
    for path, data in files.items():
        text = decode(data)
        if text is None:
            continue
        for number, line in enumerate(text.splitlines(), start=1):
            if CONFLICT_PATTERN.match(line):
                failures.append(f"{path}:{number} 含未解决的冲突标记")


def check_secrets(files, failures):
    for path, data in files.items():
        text = decode(data)
        if text is not None and SECRET_PATTERN.search(text):
            failures.append(f"{path} 疑似包含明文 API Key（sk-…）")


def check_build_config(files, failures):
    text = decode(files.get("app/build.gradle.kts", b""))
    if text is not None and ".nmtest" in text:
        failures.append("app/build.gradle.kts 写死了 .nmtest；请用 -PappIdSuffix=.nmtest 构建隔离包")


def check_service_run_blocking(files, failures):
    bad = []
    for path, data in files.items():
        if not SERVICE_PATTERN.match(path):
            continue
        text = decode(data)
        if text is None:
            continue
        for number, line in enumerate(strip_comments(text).splitlines(), start=1):
            if re.search(r"\brunBlocking\b", line):
                bad.append(f"{path}:{number}")
    if bad:
        failures.append("service 层禁止 runBlocking：" + ", ".join(bad))


def check_node_syntax(files, failures):
    if shutil.which("node") is None:
        return
    with tempfile.TemporaryDirectory() as directory:
        for path, data in files.items():
            if not JS_PATTERN.match(path):
                continue
            target = Path(directory) / Path(path).name
            target.write_bytes(data)
            result = subprocess.run(
                ["node", "--check", str(target)],
                capture_output=True,
                text=True,
            )
            if result.returncode != 0:
                failures.append(f"{path} 语法错误（node --check 失败）")


def check_templates_json(files, failures):
    path = "app/src/main/assets/extract/templates.json"
    if path not in files:
        return
    try:
        json.loads(decode(files[path]) or "null")
    except json.JSONDecodeError:
        failures.append(f"{path} 不是合法 JSON")


def check_python_syntax(files, failures):
    for path, data in files.items():
        if not PYTHON_PATTERN.match(path):
            continue
        text = decode(data)
        if text is None:
            continue
        try:
            compile(text, path, "exec")
        except SyntaxError as error:
            failures.append(f"{path}:{error.lineno} 语法错误：{error.msg}")


def check_snapshot_table(files, staged, failures):
    if SNAPSHOT_TEST not in files and SNAPSHOT_DOC not in files:
        return
    if staged:
        tests = decode(load(SNAPSHOT_TEST, True)) or ""
        doc = decode(load(SNAPSHOT_DOC, True)) or ""
    else:
        tests = decode(files.get(SNAPSHOT_TEST, b"")) or ""
        doc = decode(files.get(SNAPSHOT_DOC, b"")) or ""
    generated = set(re.findall(r'captureSnapshot\("([\w-]+)"', tests))
    documented = {name[: -len(".png")] for name in re.findall(r"`([\w-]+\.png)`", doc)}
    missing = sorted(generated - documented)
    if missing:
        failures.append(
            "这些快照没登记到 docs/agents/verification.md 的表格：" + ", ".join(missing)
        )


def main():
    staged = "--staged" in sys.argv[1:]
    paths = staged_paths() if staged else tree_paths()
    if staged and not paths:
        return 0
    files = {path: load(path, staged) for path in paths}
    failures = []
    check_conflicts(files, failures)
    check_secrets(files, failures)
    check_build_config(files, failures)
    check_service_run_blocking(files, failures)
    check_node_syntax(files, failures)
    check_templates_json(files, failures)
    check_python_syntax(files, failures)
    check_snapshot_table(files, staged, failures)
    for failure in failures:
        print(f"check-fast: {failure}", file=sys.stderr)
    if failures:
        print("check-fast: 已阻止，修复上述问题后重试。", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
