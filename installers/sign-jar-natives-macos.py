"""Sign the macOS native libraries packed in the Studio library JARs, as the notarization requires.

The PouchDB provider is left to sign-pouchdb-macos.py, which also seals its payload."""

from pathlib import Path
import stat
import struct
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile


THIN = {b"\xfe\xed\xfa\xce", b"\xfe\xed\xfa\xcf", b"\xce\xfa\xed\xfe", b"\xcf\xfa\xed\xfe"}


def is_macho(head):
    if head[:4] in THIN:
        return True
    # a universal binary counts a few architectures where a Java class has its version
    return head[:4] == b"\xca\xfe\xba\xbe" and len(head) == 8 and struct.unpack(">I", head[4:])[0] < 20


def sign(lib, identity):
    command = ["codesign", "--force", "--options", "runtime", "--sign", identity]
    if identity != "-":
        command.append("--timestamp")
    for jar in sorted(lib.glob("*.jar")):
        if jar.name.startswith("convertigo-provider-couchdb-"):
            continue
        with ZipFile(jar) as source:
            natives = [entry for entry in source.infolist()
                       if not entry.is_dir() and is_macho(source.open(entry).read(8))]
            if not natives:
                continue
            with TemporaryDirectory(dir=lib) as work:
                signed = {}
                for index, entry in enumerate(natives):
                    native = Path(work) / str(index)
                    native.write_bytes(source.read(entry))
                    subprocess.run([*command, native], check=True)
                    signed[entry.filename] = native.read_bytes()
                    print(f"signed {jar.name}!{entry.filename}")
                updated = Path(work) / jar.name
                with ZipFile(updated, "w") as target:
                    for entry in source.infolist():
                        data = signed.get(entry.filename)
                        target.writestr(entry, source.read(entry) if data is None else data)
                updated.chmod(stat.S_IMODE(jar.stat().st_mode))
                updated.replace(jar)


if __name__ == "__main__":
    sign(Path(sys.argv[1]), sys.argv[2])
