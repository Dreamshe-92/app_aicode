#!/usr/bin/env python3
"""Build Guanyinping Bot 2.4.0 (native AI + Live2D Cubism + sprite) without Gradle."""
from pathlib import Path
import hashlib
import io
import json
import os
import shutil
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
SOURCE = HERE / "source"
APP = SOURCE / "app" / "src" / "main"
CUBISM = HERE / "cubism"
SDK = Path(os.environ["ANDROID_HOME"])
JAVA_HOME = Path(os.environ["JAVA_HOME"])
BT = SDK / "build-tools" / "35.0.0"
ANDROID_JAR = SDK / "platforms" / "android-34" / "android.jar"
BUILD = HERE / ".build-gyp"
OUT = HERE / "dist" / "guanyin-pet-bot-2.8.2.apk"


def run(command):
    command = [str(x) for x in command]
    print("RUN", subprocess.list2cmdline(command[:6]) + (" ... (%d args)" % len(command) if len(command) > 6 else ""), flush=True)
    result = subprocess.run(command, cwd=HERE, text=True, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, encoding="utf-8", errors="replace")
    if result.stdout:
        print(result.stdout, end="", flush=True)
    if result.returncode != 0:
        raise SystemExit(f"Command failed ({result.returncode}): {subprocess.list2cmdline(command)}")
    return result.stdout


def run_bat(path, *args):
    return run(["cmd.exe", "/d", "/c", str(path), *args])


required = [BT / "aapt2.exe", BT / "d8.bat", BT / "zipalign.exe", BT / "apksigner.bat",
            ANDROID_JAR, JAVA_HOME / "bin" / "javac.exe",
            CUBISM / "Live2DCubismCore.aar"]
for path in required:
    if not path.is_file():
        raise SystemExit(f"Missing build prerequisite: {path}")

if BUILD.exists():
    shutil.rmtree(BUILD)
for folder in ["classes", "dex", "gen", "core"]:
    (BUILD / folder).mkdir(parents=True)
OUT.parent.mkdir(parents=True, exist_ok=True)

# Unpack official Core AAR (classes.jar + jni/<abi>/libLive2DCubismCoreJNI.so)
core_dir = BUILD / "core"
with zipfile.ZipFile(CUBISM / "Live2DCubismCore.aar") as aar:
    aar.extractall(core_dir)
core_jar = core_dir / "classes.jar"
if not core_jar.is_file():
    raise SystemExit("Core classes.jar missing inside Live2DCubismCore.aar")

# Resources + assets link
link_cmd = [BT / "aapt2.exe", "compile", "--dir", APP / "res", "-o", BUILD / "res.zip"]
run(link_cmd)
link_args = [BT / "aapt2.exe", "link", "-o", BUILD / "base.apk", "-I", ANDROID_JAR,
             "--manifest", APP / "AndroidManifest.xml", "--java", BUILD / "gen",
             "--min-sdk-version", "24", "--target-sdk-version", "34"]
if (APP / "assets").is_dir():
    link_args += ["-A", str(APP / "assets")]
link_args.append(BUILD / "res.zip")
run(link_args)

# Compile app Java + official Cubism Java Framework sources against Core classes.jar
app_java = sorted((APP / "java").rglob("*.java"))
fw_java = sorted((CUBISM / "java").rglob("*.java"))
gen_java = sorted((BUILD / "gen").rglob("*.java"))
all_java = gen_java + app_java + fw_java
print(f"Compiling {len(app_java)} app java + {len(fw_java)} framework java + {len(gen_java)} gen", flush=True)
def write_argfile(name, args):
    af = BUILD / name
    lines = []
    for a in args:
        t = str(a).replace(chr(92), '/')
        lines.append('"' + t + '"')
    af.write_text(chr(10).join(lines), encoding='utf-8')
    return '@' + str(af)

javac_args = ['-encoding', 'UTF-8', '-source', '1.8', '-target', '1.8',
              '-classpath', str(ANDROID_JAR) + os.pathsep + str(core_jar),
              '-d', str(BUILD / 'classes')] + [str(x) for x in all_java]
run([JAVA_HOME / 'bin' / 'javac.exe', write_argfile('javac.args', javac_args)])

class_files = sorted((BUILD / 'classes').rglob('*.class'))
class_files = sorted((BUILD / "classes").rglob("*.class"))
print(f"Dexing {len(class_files)} class files + Core classes.jar", flush=True)
d8_args = ["--release", "--min-api", "24", "--lib", str(ANDROID_JAR),
        "--output", str(BUILD / "dex")] + [str(p) for p in class_files] + [str(core_jar)]
d8_af = BUILD / "d8.args"
d8_af.write_text("\n".join(str(x).replace(chr(92), '/') for x in d8_args), encoding="utf-8")
run_bat(BT / "d8.bat", "@" + str(d8_af))

with_dex = BUILD / "with-dex.apk"
shutil.copyfile(BUILD / "base.apk", with_dex)
with zipfile.ZipFile(with_dex, "a", compression=zipfile.ZIP_DEFLATED) as archive:
    archive.write(BUILD / "dex" / "classes.dex", "classes.dex")
    # Package native Core JNI libraries
    jni_root = core_dir / "jni"
    for so in sorted(jni_root.rglob("libLive2DCubismCoreJNI.so")):
        abi = so.parent.name
        arc = f"lib/{abi}/{so.name}"
        archive.writestr(arc, so.read_bytes(), compress_type=zipfile.ZIP_STORED)
        print("Packed native lib:", arc, so.stat().st_size, flush=True)

aligned = BUILD / "aligned.apk"
run([BT / "zipalign.exe", "-f", "4", with_dex, aligned])
ks_file = Path(os.environ.get("GYP_KEYSTORE", str(SOURCE / "keystore" / "guanyinping.keystore")))
ks_pass = os.environ.get("GYP_KEYSTORE_PASS", "")
key_pass = os.environ.get("GYP_KEY_PASS", ks_pass)
key_alias = os.environ.get("GYP_KEY_ALIAS", "guanyinping")
if not ks_file.is_file() or not ks_pass:
    raise SystemExit("Signing requires GYP_KEYSTORE (or default path) and GYP_KEYSTORE_PASS env vars.")
run_bat(BT / "apksigner.bat", "sign", "--ks", ks_file,
        "--ks-key-alias", key_alias, "--ks-pass", "pass:" + ks_pass,
        "--key-pass", "pass:" + key_pass, "--out", OUT, aligned)
cert_output = run_bat(BT / "apksigner.bat", "verify", "--verbose", "--print-certs", OUT)
expected_cert = os.environ.get("GYP_EXPECT_CERT_SHA256", "").lower()
if expected_cert and expected_cert not in cert_output.lower():
    raise SystemExit("Signed APK certificate does not match GYP_EXPECT_CERT_SHA256")

aapt = BT / "aapt.exe"
badging = run([aapt, "dump", "badging", OUT]) if aapt.is_file() else run([BT / "aapt2.exe", "dump", "badging", OUT])
(HERE / "dist" / "apk-badging.txt").write_text(badging, encoding="utf-8")
(HERE / "dist" / "apk-signature.txt").write_text(cert_output, encoding="utf-8")

receipt = {
    "apk": str(OUT),
    "package": "com.gyp.desktop.pet",
    "versionName": "2.8.2",
    "versionCode": 21,
    "sha256": hashlib.sha256(OUT.read_bytes()).hexdigest(),
    "certificateSha256": expected_cert,
    "build": "custom-aapt2-javac-d8-zipalign-apksigner + Live2D Cubism R6 Java/Core",
}
(HERE / "dist" / "build-receipt.json").write_text(json.dumps(receipt, ensure_ascii=False, indent=2), encoding="utf-8")
print("BUILD_OK " + json.dumps(receipt, ensure_ascii=False), flush=True)
