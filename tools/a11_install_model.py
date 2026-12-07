"""Install the pinned visual model into an installed GaleriAra debug build."""
import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile
import uuid

EXPECTED = "4bd22c1cab0e6b2a725a3d9e729c3a3c0338f5a2ecf34349cbed4c6aeaeb17bd"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    adb = [args.adb, "-s", args.serial]
    install(adb, args.model, "visual.onnx", EXPECTED)


def install(adb, source, name, expected):
    private = ["shell", "run-as", "com.galeriara"]
    token = uuid.uuid4().hex
    remote = f"/data/local/tmp/galeriara-{token}"
    staged = f"files/models/{token}.partial"

    def run(*command):
        return subprocess.check_output(adb + list(command))

    with source.open("rb") as model:
        if hashlib.file_digest(model, "sha256").hexdigest() != expected:
            raise ValueError(f"Unexpected SHA-256 for {name}")
        run(*private, "mkdir", "-p", "files/models")
        destination = f"files/models/{name}"
        probe = subprocess.run(adb + private + ["sha256sum", destination], capture_output=True)
        if probe.returncode == 0 and probe.stdout.decode().split()[0] == expected:
            print("Verified", name)
            return
        model.seek(0)
        try:
            with tempfile.TemporaryDirectory() as directory:
                chunk = Path(directory) / "part"
                while data := model.read(8 * 1024 * 1024):
                    chunk.write_bytes(data)
                    run("push", str(chunk), remote)
                    run("shell", f"run-as com.galeriara tee -a {staged} < {remote} > /dev/null")
            if run(*private, "sha256sum", staged).decode().split()[0] != expected:
                raise ValueError("Incomplete device transfer")
            run(*private, "mv", staged, destination)
        finally:
            run("shell", "rm", "-f", remote)
            run(*private, "rm", "-f", staged)
    print("Installed and verified", name)


if __name__ == "__main__":
    main()
