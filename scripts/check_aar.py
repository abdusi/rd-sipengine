"""Check the published AAR against the Java and JNI inputs of the checked-out tag."""
from io import BytesIO
from pathlib import Path
import sys
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
main = root / "src/main"
abis = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
libs = ("libpjsua2.so", "libc++_shared.so")

with ZipFile(sys.argv[1]) as aar:
    assert "AndroidManifest.xml" in aar.namelist()
    expected = {f"jni/{abi}/{lib}" for abi in abis for lib in libs}
    assert {name for name in aar.namelist() if name.endswith(".so")} == expected
    for name in expected:
        assert aar.read(name) == (main / "jniLibs" / name[4:]).read_bytes(), name
    rules = aar.read("proguard.txt").decode().splitlines()
    for rule in (root / "consumer-rules.pro").read_text().splitlines():
        if rule.startswith("-keep"):
            assert rule in rules, rule
    with ZipFile(BytesIO(aar.read("classes.jar"))) as jar:
        classes = set(jar.namelist())
        sources = list((main / "java/org/pjsip").rglob("*.java"))
        assert sources
        for source in sources:
            name = source.relative_to(main / "java").with_suffix(".class").as_posix()
            assert name in classes, name
print(f"Verified {len(sources)} Java wrappers, {len(expected)} JNI files and consumer rules")
