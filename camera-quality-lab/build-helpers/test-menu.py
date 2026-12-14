"""Compile the production Activity against host-only Sony, Canvas, and key doubles."""
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory
import sys
from fake_android import generate

home = Path(__file__).resolve().parents[1]
with TemporaryDirectory(prefix="ilce-menu-test-") as tmp:
    fake = Path(tmp) / "fake"
    classes = Path(tmp) / "classes"
    classes.mkdir()
    generate(fake)
    sources = list(fake.rglob("*.java")) + list((home / "camera/src").rglob("*.java"))
    sources += [home / "build-helpers/HostMenu.java", home / "build-helpers/HostProbe.java"]
    run(["java", "-jar", sys.argv[1], "-1.8", "-proc:none", "-warn:none",
         "-d", str(classes), *map(str, sources)], check=True)
    (home / "out").mkdir(exist_ok=True)
    run(["java", "-Djava.awt.headless=true", "-Xmx64m", "-cp", str(classes), "ilce.qualitylab.HostMenu"], check=True, cwd=home)
