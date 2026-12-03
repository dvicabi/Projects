#!/usr/bin/env python3
"""Build an isolated instrumentation APK from the current production Java files."""
from pathlib import Path
import hashlib
import json
import os
import shutil
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = ROOT / "build/android-smoke"
SDK = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", "")))
TOOLS = SDK / "build-tools" / os.environ.get("CABESSA_BUILD_TOOLS_VERSION", "35.0.0")
ANDROID = SDK / "platforms/android-35/android.jar"


def run(*args):
    subprocess.run([str(value) for value in args], check=True)


def main():
    for path in [ANDROID, TOOLS / "aapt2", TOOLS / "lib/d8.jar", TOOLS / "apksigner"]:
        if not path.is_file():
            raise SystemExit(f"Missing SDK input: {path}")
    if OUT.exists():
        shutil.rmtree(OUT)
    for part in ["classes", "dex", "assets", "generated"]:
        (OUT / part).mkdir(parents=True)
    run("ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
        "color=c=0x32425a:s=360x640:r=24", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
        "-t", "60", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k",
        "-movflags", "+faststart", OUT / "assets/fixture.mp4")
    resources = OUT / "resources"
    shutil.copytree(HERE / "res", resources)
    branding = sorted((ROOT / "patches/src/main/resources/cabessa-branding").rglob("*.xml"))
    for asset in branding:
        destination = resources / asset.relative_to(ROOT / "patches/src/main/resources/cabessa-branding")
        destination.parent.mkdir(parents=True, exist_ok=True)
        if destination.exists():
            raise SystemExit("Test resource collides with the production branding asset")
        shutil.copyfile(asset, destination)
    run(TOOLS / "aapt2", "compile", "--dir", resources, "-o", OUT / "resources.zip")
    run(TOOLS / "aapt2", "link", "-o", OUT / "resources.apk", "-I", ANDROID,
        "--manifest", HERE / "AndroidManifest.xml", "--min-sdk-version", "28", "--target-sdk-version", "37",
        "-A", OUT / "assets", "--java", OUT / "generated", OUT / "resources.zip")
    production = sorted((ROOT / "extensions/extension/src/main/java").rglob("*.java"))
    relationship_doubles = {"FollowingPageNative.java", "RelationshipStatusNative.java", "RelationshipUnfollowNative.java"}
    sources = [p for p in production if p.name not in
               ({"SingleReelSource.java", "SharedReelLoader.java", "FollowingNative.java"} | relationship_doubles)]
    loader = next(p for p in production if p.name == "SharedReelLoader.java").read_text()
    for original, replacement in {
        "public static Object nativeFetch(Object session, String jsonIds, String module, NativeReelCallback callback) { return null; }":
            "public static Object nativeFetch(Object session, String jsonIds, String module, NativeReelCallback callback) { return SmokeNativeBridge.fetch(session,jsonIds,module,callback); }",
        "public static void nativeCancel(Object request) {}":
            "public static void nativeCancel(Object request) { SmokeNativeBridge.cancel(request); }",
    }.items():
        if loader.count(original) != 1:
            raise SystemExit("Native test bridge contract changed; review before modifying the harness")
        loader = loader.replace(original, replacement)
    loader_file = OUT / "generated/com/feurstagram/extension/SharedReelLoader.java"
    loader_file.parent.mkdir(parents=True, exist_ok=True)
    loader_file.write_text(loader)
    following = next(p for p in production if p.name == "FollowingNative.java").read_text()
    for original,replacement in {
        "public static Object session(Activity activity){return null;}":
            "public static Object session(Activity activity){return SmokeNativeBridge.session(activity);}",
        "public static String owner(Object session){return null;}":
            "public static String owner(Object session){return SmokeNativeBridge.owner(session);}",
        "public static Object fetch(Object session,String path,String cursor,FollowingCallback callback){return null;}":
            "public static Object fetch(Object session,String path,String cursor,FollowingCallback callback){return SmokeRelationshipBridge.fetch(session,path,cursor,callback);}",
        "public static void cancel(Object request){}":
            "public static void cancel(Object request){SmokeRelationshipBridge.cancel(request);}",
        "public static List<?> users(Object response){return null;}":
            "public static List<?> users(Object response){return response instanceof SmokeRelationshipBridge.Page?((SmokeRelationshipBridge.Page)response).users:null;}",
        "public static String cursor(Object response){return null;}":
            "public static String cursor(Object response){return response instanceof SmokeRelationshipBridge.Page?((SmokeRelationshipBridge.Page)response).cursor:null;}",
        "public static String id(Object user){return null;}":
            "public static String id(Object user){return user instanceof SmokeRelationshipBridge.User?((SmokeRelationshipBridge.User)user).id:null;}",
        "public static String username(Object user){return null;}":
            "public static String username(Object user){return user instanceof SmokeRelationshipBridge.User?((SmokeRelationshipBridge.User)user).name:null;}",
    }.items():
        if following.count(original)!=1:
            raise SystemExit("Synthetic session bridge contract changed; review the fixture before continuing")
        following=following.replace(original,replacement)
    (loader_file.parent / "FollowingNative.java").write_text(following)
    replacements = {
        "FollowingPageNative.java": {
            "public static boolean acknowledged(Object response){return false;}":
                "public static boolean acknowledged(Object response){return response instanceof SmokeRelationshipBridge.Page;}",
            "public static List<?> rawUsers(Object response){return null;}":
                "public static List<?> rawUsers(Object response){return FollowingNative.users(response);}",
            "public static Boolean hasMore(Object response){return null;}":
                "public static Boolean hasMore(Object response){return response instanceof SmokeRelationshipBridge.Page?((SmokeRelationshipBridge.Page)response).more:null;}",
        },
        "RelationshipStatusNative.java": {
            "public static Object request(Object session,String owner,String target,RelationshipStatusCallback callback){return null;}":
                "public static Object request(Object session,String owner,String target,RelationshipStatusCallback callback){return SmokeRelationshipBridge.status(session,owner,target,callback);}",
            "public static boolean acknowledged(Object response){return false;}":
                "public static boolean acknowledged(Object response){return response!=null;}",
        },
        "RelationshipUnfollowNative.java": {
            "static Object request(Activity activity,Object session,String owner,String target,RelationshipUnfollowCallback callback){return null;}":
                "static Object request(Activity activity,Object session,String owner,String target,RelationshipUnfollowCallback callback){return SmokeRelationshipBridge.write(activity,session,owner,target,callback);}",
            "static boolean acknowledged(Object response){return false;}":
                "static boolean acknowledged(Object response){return Boolean.TRUE.equals(response);}",
        },
    }
    for name, mapping in replacements.items():
        source = next(p for p in production if p.name == name).read_text()
        for original, replacement in mapping.items():
            if source.count(original) != 1:
                raise SystemExit("Relationship smoke bridge contract changed: " + name)
            source = source.replace(original, replacement)
        (loader_file.parent / name).write_text(source)
    sources += sorted((HERE / "java").rglob("*.java"))
    sources += sorted((OUT / "generated").rglob("*.java"))
    run("javac", "--release", "17", "-encoding", "UTF-8", "-classpath", ANDROID,
        "-d", OUT / "classes", *sources)
    with zipfile.ZipFile(OUT / "classes.jar", "w", zipfile.ZIP_DEFLATED) as archive:
        for path in (OUT / "classes").rglob("*.class"):
            archive.write(path, path.relative_to(OUT / "classes"))
    run("java", "-cp", TOOLS / "lib/d8.jar", "com.android.tools.r8.D8", "--release", "--min-api", "28",
        "--lib", ANDROID, "--output", OUT / "dex", OUT / "classes.jar")
    shutil.copyfile(OUT / "resources.apk", OUT / "unsigned.apk")
    with zipfile.ZipFile(OUT / "unsigned.apk", "a", zipfile.ZIP_DEFLATED) as archive:
        for path in (OUT / "dex").glob("*.dex"):
            archive.write(path, path.name)
    # This disposable key signs only the isolated test package. Never the release APK.
    run("keytool", "-genkeypair", "-noprompt", "-keystore", OUT / "smoke-only.p12", "-storetype", "PKCS12",
        "-storepass", "android", "-keypass", "android", "-alias", "smoke", "-keyalg", "RSA", "-keysize", "2048",
        "-validity", "2", "-dname", "CN=Cabessa Framework Test Only")
    run(TOOLS / "zipalign", "-P", "16", "-f", "4", OUT / "unsigned.apk", OUT / "aligned.apk")
    run(TOOLS / "apksigner", "sign", "--ks", OUT / "smoke-only.p12", "--ks-pass", "pass:android",
        "--key-pass", "pass:android", "--out", OUT / "cabessa-framework-smoke.apk", OUT / "aligned.apk")
    (OUT / "source-receipt.json").write_text(json.dumps({
        "production_sources": {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest()
                               for p in production if p.name != "SingleReelSource.java"},
        "production_branding_resources": {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest()
                                         for p in branding},
        "test_doubles": ["SingleReelSource allows only local file/loopback fixtures; production CDN gate excluded from this APK",
                         "Only nativeFetch/nativeCancel placeholder bridge bodies in SharedReelLoader are replaced; its lifecycle and request gate remain production code",
                         "FollowingNative session/owner placeholder bridges resolve only synthetic SmokeHostActivity/SmokeUiActivity sessions; actual identity, handoff, invalidation and Activity playback logic remain production code",
                         "FollowingNative directory, FollowingPageNative metadata, RelationshipStatusNative request/status and RelationshipUnfollowNative request/status placeholders use an in-memory synthetic fixture; no actual Instagram parser, network or account is involved",
                         "Local file intents are redirected to a private synthetic picker/provider; real Activity results, content descriptors and production IO run under one UID, not a vendor picker or cross-UID grant test"],
        "scope": "Android framework and synthetic caller; no Instagram account or real Story integration",
    }, indent=2) + "\n")
    print(OUT / "cabessa-framework-smoke.apk")


if __name__ == "__main__":
    main()
