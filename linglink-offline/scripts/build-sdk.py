#!/usr/bin/env python3
"""Build a signed debug APK directly with Android SDK tools when Gradle is unavailable."""
import argparse
import functools
import hashlib
import os
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
WORK = ROOT / ".sdk-build"
GOOGLE = "https://dl.google.com/dl/android/maven2"
CENTRAL = "https://repo.maven.apache.org/maven2"
NS = "http://maven.apache.org/POM/4.0.0"
ANDROID = "{http://schemas.android.com/apk/res/android}"
TOOLS = "{http://schemas.android.com/tools}"
ET.register_namespace("android", ANDROID[1:-1])
ET.register_namespace("tools", TOOLS[1:-1])


def version(v):
    return tuple((0, int(x)) if x.isdigit() else (1, x) for x in re.findall(r"\d+|[A-Za-z]+", v))


def artifact(group, name, ver, suffix):
    rel = f"{group.replace('.', '/')}/{name}/{ver}/{name}-{ver}.{suffix}"
    repos = (GOOGLE, CENTRAL) if group.startswith(
        ("androidx.", "com.android.tools", "com.google.android.", "com.google.mlkit", "com.google.firebase")
    ) else (CENTRAL, GOOGLE)
    dest = WORK / "maven" / rel
    if not dest.is_file():
        dest.parent.mkdir(parents=True, exist_ok=True)
        tmp = dest.with_suffix(f".{suffix}.tmp")
        try:
            for repo in repos:
                try:
                    with urllib.request.urlopen(f"{repo}/{rel}", timeout=45) as src, tmp.open("wb") as out:
                        shutil.copyfileobj(src, out)
                    tmp.replace(dest)
                    break
                except urllib.error.HTTPError as error:
                    if error.code not in (403, 404):
                        raise
            else:
                raise RuntimeError(f"Maven artifact not found: {rel}")
        finally:
            tmp.unlink(missing_ok=True)
    return dest


def txt(element, tag, default=None):
    return element.findtext(f"{{{NS}}}{tag}", default=default)


def interpolate(value, props):
    if value is None:
        return None
    for _ in range(10):
        rendered = re.sub(r"\$\{([^}]+)}", lambda m: props.get(m[1], m[0]), value)
        if rendered == value:
            return rendered
        value = rendered
    raise ValueError(f"Cyclic POM property: {value}")


@functools.lru_cache(maxsize=None)
def pom(group, name, ver):
    node = ET.parse(artifact(group, name, ver, "pom")).getroot()
    props, managed = {}, {}
    parent = node.find(f"{{{NS}}}parent")
    if parent is not None:
        _, inherited_props, inherited_managed, _ = pom(
            txt(parent, "groupId"), txt(parent, "artifactId"), txt(parent, "version"))
        props.update(inherited_props)
        managed.update(inherited_managed)
    props.update({"project.version": ver, "pom.version": ver, "project.groupId": group,
                  "project.artifactId": name, "groupId": group, "version": ver})
    for prop in node.findall(f"{{{NS}}}properties/*"):
        props[prop.tag.split("}")[-1]] = prop.text or ""

    def dependencies(path, management=False):
        for item in node.findall(path, {"p": NS}):
            key = tuple(interpolate(txt(item, field), props) for field in ("groupId", "artifactId"))
            managed_version, managed_scope = managed.get(key, (None, "compile"))
            scope = txt(item, "scope", managed_scope)
            if not management and (scope in ("test", "provided", "system") or txt(item, "optional") == "true"):
                continue
            dep_ver = interpolate(txt(item, "version"), props) or managed_version
            if not dep_ver or "${" in dep_ver:
                raise RuntimeError(f"Unresolved POM dependency {key} in {name}:{ver}")
            if dep_ver.startswith(("[", "(")):
                # The bundled ML Kit graph only needs minimum or exactly pinned versions.
                dep_ver = dep_ver[1:].split(",", 1)[0].rstrip("])")
            yield key, dep_ver, scope

    for key, dep_ver, scope in dependencies("p:dependencyManagement/p:dependencies/p:dependency", management=True):
        if scope == "import":
            managed.update(pom(*key, dep_ver)[2])
        else:
            managed[key] = dep_ver, scope
    return txt(node, "packaging", "jar"), props, managed, tuple(dependencies("p:dependencies/p:dependency"))


def resolve(roots):
    nodes = {}
    to_visit = list(roots)
    while to_visit:
        group, name, ver = to_visit.pop()
        key = group, name
        if key in nodes and version(nodes[key]) >= version(ver):
            continue
        nodes[key] = ver
        to_visit.extend((*key, ver) for key, ver, _ in pom(group, name, ver)[3])
    return [artifact(group, name, ver, "aar" if kind == "aar" else "jar")
            for (group, name), ver in sorted(nodes.items())
            if (kind := pom(group, name, ver)[0]) in ("aar", "jar", "bundle")]


def run(*cmd):
    subprocess.run([str(x) for x in cmd], check=True)


def unzip_member(z, member, output):
    output.parent.mkdir(parents=True, exist_ok=True)
    with z.open(member) as src, output.open("wb") as dest:
        shutil.copyfileobj(src, dest)


def app_artifacts():
    jars = resolve([
        ("com.google.mlkit", "text-recognition", "16.0.1"),
        ("com.google.mlkit", "text-recognition-chinese", "16.0.1"),
        ("com.google.mlkit", "text-recognition-devanagari", "16.0.1"),
        ("com.google.mlkit", "text-recognition-japanese", "16.0.1"),
        ("com.google.mlkit", "text-recognition-korean", "16.0.1"),
        ("org.jetbrains.kotlin", "kotlin-stdlib", "1.9.24"),
    ])
    # Kotlin 1.8 folded the previously separate JDK 7/8 implementations into stdlib.
    return [jar for jar in jars if not jar.name.startswith(("kotlin-stdlib-jdk7-", "kotlin-stdlib-jdk8-"))]


def build():
    sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
    tools = sdk / "build-tools/36.1.0"
    platform = sdk / "platforms/android-36/android.jar"
    jdk = Path(os.environ["JAVA_HOME"]) / "bin"
    if not platform.is_file() or not (tools / "aapt2").is_file():
        raise RuntimeError("Install Android SDK platform 36 and build-tools 36.1.0")
    libraries = APP / "libs"
    sherpa = libraries / "sherpa-onnx-1.13.8.aar"
    if not sherpa.is_file():
        raise RuntimeError("Run the speech fetch script to get the Sherpa runtime before building")
    dependencies = (app_artifacts() + [sherpa]
                    + sorted(path for path in libraries.glob("*.aar") if not path.name.startswith("sherpa-onnx-"))
                    + sorted(libraries.glob("*.jar")))
    build_dir = WORK / "package"
    if build_dir.exists():
        shutil.rmtree(build_dir)
    build_dir.mkdir(parents=True)
    jars, manifests, packages, resources = [], [], set(), []
    native_assets = {}
    for dep in dependencies:
        if dep.suffix == ".jar":
            jars.append(dep)
            continue
        folder = build_dir / "aar" / dep.stem
        with zipfile.ZipFile(dep) as z:
            for member in z.namelist():
                if member.endswith("/"):
                    continue
                out = folder / member
                if member == "AndroidManifest.xml":
                    unzip_member(z, member, out)
                    manifests.append(out)
                    package = ET.parse(out).getroot().get("package")
                    if package:
                        packages.add(package)
                elif member == "classes.jar" or (member.startswith("libs/") and member.endswith(".jar")):
                    unzip_member(z, member, out)
                    jars.append(out)
                elif member.startswith("res/"):
                    unzip_member(z, member, out)
                elif member.startswith(("jni/arm64-v8a/", "assets/")):
                    unzip_member(z, member, out)
                    native_assets[member.replace("jni/", "lib/", 1) if member.startswith("jni/") else member] = out
        if (folder / "res").is_dir():
            flats = folder / "compiled.zip"
            run(tools / "aapt2", "compile", "--dir", folder / "res", "-o", flats)
            resources.append(flats)
    for lib in sorted((APP / "src/main/jniLibs/arm64-v8a").glob("*.so")):
        native_assets[f"lib/arm64-v8a/{lib.name}"] = lib
    if "lib/arm64-v8a/liblinglink_offline_translation.so" not in native_assets:
        raise RuntimeError("Build the translation JNI library before assembling the APK")

    merger = resolve([("com.android.tools.build", "manifest-merger", "31.13.2")])
    manifest = build_dir / "AndroidManifest.xml"
    main_manifest = build_dir / "main.xml"
    main_tree = ET.parse(APP / "src/main/AndroidManifest.xml")
    main_tree.getroot().set("package", "com.linglink.offline")
    main_tree.write(main_manifest, encoding="utf-8", xml_declaration=True)
    run(jdk / "java", "-cp", os.pathsep.join(map(str, merger)), "com.android.manifmerger.Merger",
        "--main", main_manifest,
        "--libs", os.pathsep.join(map(str, manifests)),
        "--out", manifest, "--property", "PACKAGE=com.linglink.offline",
        "--property", "MIN_SDK_VERSION=24", "--property", "TARGET_SDK_VERSION=36")
    tree = ET.parse(manifest)
    tree.getroot().set(ANDROID + "versionCode", "1")
    tree.getroot().set(ANDROID + "versionName", "1.0")
    for permission in tree.getroot().findall("uses-permission"):
        if permission.get(ANDROID + "name") == "android.permission.INTERNET":
            tree.getroot().remove(permission)
    for element in tree.iter():
        for attr in list(element.attrib):
            if attr.startswith(TOOLS):
                del element.attrib[attr]
    tree.write(manifest, encoding="utf-8", xml_declaration=True)
    resource_apk = build_dir / "resources.apk"
    generated = build_dir / "generated"
    run(tools / "aapt2", "link", "-o", resource_apk, "-I", platform, "--manifest", manifest,
        "--debug-mode", "--java", generated, "--auto-add-overlay", "--extra-packages", ":".join(sorted(packages)),
        *[value for resource in resources for value in ("-R", resource)])

    java = sorted((APP / "src/main/java").rglob("*.java")) + sorted(generated.rglob("*.java"))
    classes = build_dir / "classes"
    classes.mkdir()
    run(jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-classpath",
        os.pathsep.join(map(str, [platform, *jars])), "-d", classes, *java)
    program = build_dir / "program.jar"
    run(jdk / "jar", "cf", program, "-C", classes, ".")
    dex = build_dir / "dex"
    dex.mkdir()
    run(jdk / "java", "-Xmx2g", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8",
        "--release", "--min-api", "24", "--lib", platform, "--output", dex, program, *jars)

    unaligned = build_dir / "unaligned.apk"
    shutil.copyfile(resource_apk, unaligned)
    with zipfile.ZipFile(unaligned, "a") as apk:
        for file in sorted(dex.glob("classes*.dex")):
            apk.write(file, file.name, zipfile.ZIP_DEFLATED)
        for name, file in sorted(native_assets.items()):
            apk.write(file, name, zipfile.ZIP_STORED)
    aligned = build_dir / "aligned.apk"
    run(tools / "zipalign", "-P", "16", "-f", "4", unaligned, aligned)
    key = Path(os.environ.get("ANDROID_DEBUG_KEYSTORE", WORK / "debug.keystore"))
    if not key.is_file():
        run(jdk / "keytool", "-genkeypair", "-noprompt", "-keystore", key,
            "-storepass", "android", "-keypass", "android", "-alias", "androiddebugkey",
            "-dname", "CN=Android Debug,O=Android,C=US", "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000")
    output = ROOT / "dist/linglink-offline-arm64.apk"
    output.parent.mkdir(exist_ok=True)
    run(jdk / "java", "-jar", tools / "lib/apksigner.jar", "sign", "--ks", key,
        "--ks-pass", "pass:android", "--key-pass", "pass:android", "--ks-key-alias", "androiddebugkey",
        "--v4-signing-enabled", "false", "--out", output, aligned)
    run(jdk / "java", "-jar", tools / "lib/apksigner.jar", "verify", "--verbose", output)
    with output.open("rb") as stream:
        print(f"{output}\nSHA-256 {hashlib.file_digest(stream, 'sha256').hexdigest()}")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--download-only", action="store_true")
    args = cli.parse_args()
    try:
        if args.download_only:
            for path in app_artifacts():
                print(path.relative_to(ROOT))
        else:
            build()
    except subprocess.CalledProcessError as error:
        sys.exit(f"{Path(error.cmd[0]).name} exited with status {error.returncode}")
    except (OSError, ValueError, RuntimeError) as error:
        sys.exit(str(error))
