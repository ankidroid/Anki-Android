# SPDX-License-Identifier: AGPL-3.0-or-later
"""Build the Android scheduler for the requested ABIs or its macOS JNI test equivalent."""

import argparse
import hashlib
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path
from urllib.request import urlopen

from inference import DESKTOP, import_engine

HERE = Path(__file__).resolve().parent
BRIDGE = "32ff85901886565ec5921674a1465e5ebc765252"
ANKI = "c06370ff4d87cb48d825f90cc83e02b9a4e84ecd"
VERSION = "0.1.77-anki26.09.4"
TARGETS = {
    "arm64-v8a": "aarch64-linux-android",
    "armeabi-v7a": "armv7-linux-androideabi",
    "x86": "i686-linux-android",
    "x86_64": "x86_64-linux-android",
}
MAVEN = "https://repo.maven.apache.org/maven2"
CORE = "10bd52f02b19be2431e19e25c6a6549c42582e05a03aef5894db702757565291"
ANDROID = "82e8d2f46d51ea4ff649c7873d133e2f44fc635156cb34f5ebf72b28c020d1e0"
TESTING = "0cf1633f5481fb9f2be5aaa267169665567244cfee0b7103c54694085b075f1b"


def fetch(
    out: Path, group: str, artifact: str, version: str, expected: str, suffix="jar"
) -> Path:
    name = f"{artifact}-{version}.{suffix}"
    path = out / name
    if not path.exists():
        if os.environ.get("CARGO_NET_OFFLINE") == "true":
            raise ValueError(f"{name} unavailable offline")
        url = f"{MAVEN}/{group.replace('.', '/')}/{artifact}/{version}/{name}"
        with urlopen(url, timeout=90) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != expected:
            raise ValueError(f"Incorrect download for {name}")
        path.write_bytes(data)
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise ValueError(f"Incorrect checksum for {name}")
    return path


def archive(repository: Path, revision: str, destination: Path) -> None:
    destination.mkdir(exist_ok=True, parents=True)
    with subprocess.Popen(
        ["git", "-C", repository, "archive", revision], stdout=subprocess.PIPE
    ) as git:
        subprocess.run(
            ["tar", "-xf", "-", "-C", destination], stdin=git.stdout, check=True
        )
        if git.wait():
            raise RuntimeError(f"Missing {revision} in {repository}")


def pinned(cache: Path, name: str, revision: str, offline: bool) -> Path:
    """Fetch immutable Git trees, materializing only the blobs used by the build."""
    repo = cache / name
    if not (repo / ".git").exists():
        repo.mkdir(parents=True, exist_ok=True)
        subprocess.run(["git", "init", "-q", repo], check=True)
        subprocess.run(
            [
                "git",
                "-C",
                repo,
                "remote",
                "add",
                "origin",
                f"https://github.com/{name}.git",
            ],
            check=True,
        )
    git = ["git", "-C", repo]
    if subprocess.run(
        [*git, "cat-file", "-e", revision], check=False, stderr=subprocess.DEVNULL
    ).returncode:
        if offline:
            raise ValueError(f"{name}@{revision} unavailable offline")
        fetch = [*git, "fetch", "--no-tags", "--depth=1"]
        if name == "JSchoreels/anki":
            # Never request the Desktop model binaries.
            fetch.append("--filter=blob:none")
        subprocess.run([*fetch, "origin", revision], check=True)
    return repo


def prepare(
    src: Path, bridge: Path | None, desktop: Path | None, offline: bool
) -> None:
    # Never patch either checkout or incorporate local modifications.
    marker = src / ".rwkv-staging"
    if src.exists() and not marker.exists():
        raise ValueError(f"Use a new build directory. Refusing to edit {src}")
    src.mkdir(parents=True, exist_ok=True)
    marker.touch()
    cache = src.parent / "sources"
    bridge = bridge or pinned(cache, "ankidroid/Anki-Android-Backend", BRIDGE, offline)
    anki = desktop or pinned(cache, "ankitects/anki", ANKI, offline)
    archive(bridge, BRIDGE, src)
    archive(anki, ANKI, src / "anki")
    for folder, repo in (
        ("ftl/core-repo", "ankitects/anki-core-i18n"),
        ("ftl/qt-repo", "ankitects/anki-desktop-ftl"),
    ):
        revision = subprocess.check_output(
            ["git", "-C", anki, "rev-parse", f"{ANKI}:{folder}"], text=True
        ).strip()
        translations = (
            desktop / folder if desktop else pinned(cache, repo, revision, offline)
        )
        archive(translations, revision, src / "anki" / folder)

    subprocess.run(
        ["git", "apply", "--no-index", HERE / "backend.patch"],
        cwd=src,
        check=True,
        env={**os.environ, "GIT_CEILING_DIRECTORIES": str(src.parent)},
    )
    rust = src / "anki/rslib/src"
    engine = desktop or pinned(cache, "JSchoreels/anki", DESKTOP, offline)
    import_engine(engine, rust / "rwkv")
    for name in ("rwkv_history.sql", "rwkv_android.rs"):
        shutil.copyfile(HERE / name, rust / name)
    (src / "anki/out").mkdir(exist_ok=True)


def compile_jni(src: Path, ndk: Path | None, abi: str | None = None) -> Path:
    protoc = shutil.which("protoc")
    if not protoc:
        raise ValueError("Install protoc first")
    env = dict(
        os.environ,
        PROTOC=protoc,
        STRINGS_JSON=str(src / "anki/out/strings.json"),
        CARGO_INCREMENTAL="0",
    )
    cargo = ["cargo", "+1.99.0", "build", "--locked", "-j", "4", "-p", "rsdroid"]
    if ndk:
        host = {
            "darwin": "darwin-x86_64",
            "linux": "linux-x86_64",
            "win32": "windows-x86_64",
        }[sys.platform]
        tools = ndk.resolve() / "toolchains/llvm/prebuilt" / host / "bin"
        target = TARGETS[abi]
        clang_target = target.replace("armv7-", "armv7a-")
        suffix = ".cmd" if sys.platform == "win32" else ""
        compiler = tools / f"{clang_target}24-clang"
        cc = str(compiler) + suffix
        key = target.replace("-", "_").upper()
        env.update(
            ANDROID_NDK_HOME=str(ndk.resolve()),
            CARGO_PROFILE_RELEASE_LTO="false",
            CARGO_PROFILE_RELEASE_CODEGEN_UNITS="16",
            CARGO_PROFILE_RELEASE_OPT_LEVEL="2",
        )
        env[f"CC_{target}"] = cc
        env[f"CXX_{target}"] = str(compiler) + "++" + suffix
        env[f"AR_{target}"] = str(tools / "llvm-ar")
        env[f"CARGO_TARGET_{key}_LINKER"] = cc
        env[f"CARGO_TARGET_{key}_RUSTFLAGS"] = "-C link-arg=-Wl,-z,max-page-size=16384"
        cargo.extend(["--release", "--target", target])
    subprocess.run(cargo, cwd=src, env=env, check=True)
    if ndk:
        lib = src / "target" / target / "release/librsdroid.so"
        stripped = src.parent / f"{abi}-librsdroid.so"
        subprocess.run(
            [tools / "llvm-strip", "--strip-unneeded", "-o", stripped, lib], check=True
        )
        return stripped
    return src / "target/debug/librsdroid.dylib"


def package(out: Path, libraries: dict[str, Path], ndk: Path | None) -> None:
    def published(artifact, digest, suffix="jar"):
        return fetch(out, "io.github.david-allison", artifact, VERSION, digest, suffix)

    if ndk:
        stock = published("anki-backend-android", ANDROID, "aar")
        result = out / "rsdroid-android-release.aar"
        native = "jni/"
    else:
        published("anki-backend-core", CORE)
        stock = published("anki-android-backend-testing", TESTING)
        result = out / "rsdroid-testing.jar"
        native = ("librsdroid.", "rsdroid.dll")
    # Keep upstream classes, web assets, and generated RPC indices together.
    # Omit unsupported ABIs so they cannot silently load the stock scheduler.
    with zipfile.ZipFile(stock) as original, zipfile.ZipFile(result, "w") as modified:
        if not libraries.keys() <= set(original.namelist()):
            raise ValueError(f"Unexpected JNI layout in {stock}")
        for item in original.infolist():
            if not item.filename.startswith(native):
                modified.writestr(item, original.read(item))
        for member, library in libraries.items():
            modified.write(library, member, compress_type=zipfile.ZIP_DEFLATED)
    print(result)


def compile_probe(out: Path) -> None:
    test = out / "test"
    test.mkdir(exist_ok=True)
    for dependency in (
        (
            "org.jetbrains.kotlin",
            "kotlin-stdlib",
            "2.4.21",
            "bd8250210584cb659847dce9cda660f8e9906e5def7fbebcea93dc6dcb6a88a3",
        ),
        (
            "com.google.protobuf",
            "protobuf-javalite",
            "4.36.2",
            "8f4f93d08cb37130ecb0bc69d376d7d27c36ff04ddb1bb27430b06caa9fa062e",
        ),
        (
            "org.jetbrains.kotlinx",
            "kotlinx-serialization-core-jvm",
            "1.12.0",
            "bcfddcac76159058ba0953af05938c17111d238cd41be7191874656454d62f1a",
        ),
        (
            "org.jetbrains.kotlinx",
            "kotlinx-serialization-json-jvm",
            "1.12.0",
            "879eb73e46cb63253ab0fa7cca4448f5c96bca1a16ff377abcb71ebab60e0631",
        ),
        (
            "org.slf4j",
            "slf4j-api",
            "1.7.36",
            "d3ef575e3e4979678dc01bf1dcce51021493b4d11fb7f1be8ad982877c16a1c0",
        ),
    ):
        fetch(test, *dependency)
    subprocess.run(
        ["javac", "-cp", f"{out}/*:{test}/*", "-d", test, HERE / "tests/Review.java"],
        check=True,
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--desktop", type=Path)
    parser.add_argument("--bridge", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, help="Omit to build the macOS test library")
    parser.add_argument("--abis", nargs="+", choices=TARGETS, default=list(TARGETS))
    parser.add_argument("--version", choices=[VERSION], default=VERSION)
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    if args.offline:
        os.environ["CARGO_NET_OFFLINE"] = "true"
        os.environ["GIT_NO_LAZY_FETCH"] = "1"
    out = args.out.resolve()
    src = out / "src"
    prepare(src, args.bridge, args.desktop, args.offline)
    if args.ndk:
        libraries = {
            f"jni/{abi}/librsdroid.so": compile_jni(src, args.ndk, abi)
            for abi in args.abis
        }
    else:
        libraries = {"librsdroid.dylib": compile_jni(src, None)}
    package(out, libraries, args.ndk)
    if not args.ndk:
        compile_probe(out)


if __name__ == "__main__":
    main()
