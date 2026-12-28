"""Validate the release repository and create a Central Portal deployment bundle."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import xml.etree.ElementTree as XML
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[2]
RELEASE = ROOT / "target/release"
REPO = RELEASE / "maven"
GROUP = "computer.nirvana.moksha"
VERSION = json.loads((ROOT / "package.json").read_text())["version"]
MODULES = {"sdk-java", "sdk-kotlin", "client", "runtime-api", "runtime-ipc",
           "diagnostics", "runtime", "browser", "browser-engine", "provider-embedded", "provider-shared"}


def artifacts(module):
    base = REPO / GROUP.replace(".", "/") / module / VERSION
    stem = base / f"{module}-{VERSION}"
    pom = XML.parse(str(stem) + ".pom")
    for field, expected in {"groupId": GROUP, "artifactId": module, "version": VERSION,
                            "packaging": "aar"}.items():
        if pom.findtext("{*}" + field) != expected:
            raise ValueError(f"Wrong {field} in {module}")
    for field in ("name", "description", "url", "licenses", "developers", "scm"):
        if pom.find("{*}" + field) is None:
            raise ValueError(f"Missing {field} in {module}")
    for dep in pom.findall("{*}dependencies/{*}dependency"):
        if dep.findtext("{*}groupId") == GROUP:
            if dep.findtext("{*}version") != VERSION or dep.findtext("{*}artifactId") not in MODULES:
                raise ValueError(f"Unresolved SDK dependency in {module}")
    for suffix in (".aar", ".module", ".pom", "-sources.jar", "-javadoc.jar"):
        file = Path(str(stem) + suffix)
        data = file.read_bytes()
        if hashlib.sha256(data).hexdigest() != Path(str(file) + ".sha256").read_text().strip():
            raise ValueError(f"Checksum mismatch for {file.name}")
        if suffix.endswith(".jar"):
            with ZipFile(file) as jar:
                if not any(n.endswith((".kt", ".java", ".html")) for n in jar.namelist()):
                    raise ValueError(f"Empty documentation or source archive: {file.name}")
        yield file, data


def bundle(sign):
    result = {"version": VERSION, "signed": sign, "files": {},
              "commit": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()}
    output = RELEASE / ("central.zip" if sign else "preview.zip")
    with tempfile.TemporaryDirectory(dir=RELEASE) as tmp:
        archive = Path(tmp) / output.name
        with ZipFile(archive, "w", compression=ZIP_DEFLATED) as zipped:
            for module in sorted(MODULES):
                for file, data in artifacts(module):
                    name = file.relative_to(REPO).as_posix()
                    zipped.writestr(name, data)
                    result["files"][name] = hashlib.sha256(data).hexdigest()
                    for algorithm in ("md5", "sha1", "sha256", "sha512"):
                        zipped.writestr(name + "." + algorithm, hashlib.new(algorithm, data).hexdigest())
                    if sign:
                        signature = subprocess.check_output(
                            ["gpg", "--batch", "--pinentry-mode", "loopback", "--passphrase-fd", "0",
                             "--armor", "--detach-sign", "--output", "-", str(file)],
                            input=os.environ["MAVEN_GPG_PASSPHRASE"].encode())
                        subprocess.run(["gpg", "--batch", "--verify", "-", str(file)],
                                       input=signature, check=True)
                        zipped.writestr(name + ".asc", signature)
        archive.replace(output)
    output.with_suffix(".json").write_text(json.dumps(result, indent=2) + "\n")
    print(f"Validated {len(result['files'])} artifacts in {output.name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--sign", action="store_true")
    bundle(parser.parse_args().sign)
