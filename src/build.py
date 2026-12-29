import hashlib, json, os, subprocess, tempfile, zipfile
from pathlib import Path

FIXED_ZIP_TIME = (2026, 1, 1, 0, 0, 0)

src = Path(__file__).resolve().parent
tmp = Path(tempfile.gettempdir()) / "otw-music-build"
tmp.mkdir(exist_ok=True)
deps = {
    "mixin": ("https://maven.fabricmc.net/net/fabricmc/sponge-mixin/0.17.5+mixin.0.8.7/sponge-mixin-0.17.5+mixin.0.8.7.jar", "03f0065023bfc3045d71bfb99872451d9ad5a0800a5a0dac34ab8c7d5c134f5d"),
    "flac": ("https://repo.maven.apache.org/maven2/org/jflac/jflac-codec/1.5.2/jflac-codec-1.5.2.jar", "36bec99e9d159cdd7419d4c27551697600cb8d65a523dca008b2f8574ff97a0c"),
    "mc": ("https://piston-data.mojang.com/v1/objects/4c2bf9e253762186ec9d85a4583ace96caa2a82e/client.jar", "14299f656b8cd21c26192296a43617c345479f7223e7e58b5383c90e3c459bb3"),
    "loader": ("https://maven.fabricmc.net/net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar", "d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad"),
    "fabric": ("https://cdn.modrinth.com/data/P7dR8mSH/versions/PBs6hru1/fabric-api-0.170.1%2B26.4.1.jar", "f12968c58ba86ada3840f3cab59db7e695974498b7aa85f7b8c759201a1f977b"),
    "mp3": ("https://repo.maven.apache.org/maven2/javazoom/jlayer/1.0.1/jlayer-1.0.1.jar", "850508c837454a1b06017c32a36876fae516de1e89a829f725fee1e6dcc52000"),
    "opus": ("https://repo.maven.apache.org/maven2/io/github/jaredmdobson/concentus/1.0.2/concentus-1.0.2.jar", "3584da8a1ac7e0814a03ce3c1b1e70250bf7b07668bc39eea1048796d6471ce3"),
}
OPUS_FROM, OPUS_TO = b"io/github/jaredmdobson/concentus", b"otw/music/opus"


def sha256_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def write_zip_entry(z: zipfile.ZipFile, arcname: str, data: bytes) -> None:
    info = zipfile.ZipInfo(arcname.replace("\\", "/"), date_time=FIXED_ZIP_TIME)
    info.compress_type = zipfile.ZIP_DEFLATED
    z.writestr(info, data)


def rename_package(data: bytes, old: bytes, new: bytes) -> bytes:
    """Renames a package in the constant pool of a class file."""
    count = int.from_bytes(data[8:10], "big")
    out, at, i = [data[:10]], 10, 1
    sizes = {3: 5, 4: 5, 5: 9, 6: 9, 7: 3, 8: 3, 9: 5, 10: 5, 11: 5, 12: 5, 15: 4, 16: 3, 17: 5, 18: 5, 19: 3, 20: 3}
    while i < count:
        tag = data[at]
        if tag == 1:
            end = at + 3 + int.from_bytes(data[at + 1:at + 3], "big")
            text = data[at + 3:end].replace(old, new)
            out.append(b"\x01" + len(text).to_bytes(2, "big") + text)
        else:
            end = at + sizes[tag]
            out.append(data[at:end])
        at = end
        i += 2 if tag in (5, 6) else 1
    return b"".join([*out, data[at:]])


def own_opus(jar: Path) -> Path:
    """The Opus library in a package of our own. NeoForge refuses to start when two mods bring the same package."""
    own = tmp / "otwopus-own.jar"
    with zipfile.ZipFile(jar) as old, zipfile.ZipFile(own, "w", zipfile.ZIP_DEFLATED) as new:
        for n in sorted(old.namelist()):
            if n.endswith(".class"):
                write_zip_entry(new, n.replace(OPUS_FROM.decode(), OPUS_TO.decode()), rename_package(old.read(n), OPUS_FROM, OPUS_TO))
    return own


neo_deps = {
    "26.3.0.119": ("neoforge/26.3.0.119/neoforge-26.3.0.119-universal", "855cf47e39d09415d7212f4043c2ade2f2d7104615643f098b4cbb28d20a7fe1"),
    "loader-12.0.17": ("fancymodloader/loader/12.0.17/loader-12.0.17", "ab14e9088bf3371f2d1e09d691505bc2049765f578b5183eb5c49c30d30157f3"),
    "bus": ("bus/8.0.5/bus-8.0.5","705e24f37752809499a5cd0c7dd31eaabf3d933c5d3b2060168e94e9ef62593a"),
    "mergetool": ("mergetool/2.0.7/mergetool-2.0.7-api","e78f586e085206e3b5699bf0a8de3ee94c59dd34d8cd5b4033e8c58e5ac9c2ec"),
}

def build_jar(neo=False) -> Path:
    libs = []
    for key, (url, digest) in deps.items():
        if neo and key in ("loader","fabric"): continue
        jar = tmp / f"otw{key}.jar"
        if not jar.exists():
            subprocess.run(["curl.exe", "-fsSL", url, "-o", jar], check=True)
        if sha256_file(jar) != digest:
            raise ValueError(jar)
        if key == "flac":
            own = tmp / "otwflac-own.jar"
            with zipfile.ZipFile(jar) as old, zipfile.ZipFile(own, "w") as new:
                for n in sorted(old.namelist()):
                    if n.startswith("org/jflac/") and n.endswith(".class"):
                        write_zip_entry(new, n.replace("org/jflac", "otw/music/flac"),
                                        rename_package(old.read(n), b"org/jflac", b"otw/music/flac"))
            jar = own
        libs.append(own_opus(jar) if key == "opus" else jar)
    if neo:
        (tmp/"neo").mkdir(exist_ok=True)
        for key,(artifact,digest) in neo_deps.items():
            jar=tmp/"neo"/(key+".jar")
            if not jar.exists():
                url=f"https://maven.neoforged.net/releases/net/neoforged/{artifact}.jar"
                subprocess.run(["curl.exe","-fsSL",url,"-o",jar],check=True)
            if sha256_file(jar)!=digest: raise ValueError(jar)
            libs.append(jar)
    else:
        with zipfile.ZipFile(tmp / "otwfabric.jar") as api:
            libs.extend(api.extract(n, tmp) for n in api.namelist() if n.endswith(".jar"))
    libs.extend((Path(os.environ["MC_LIBRARIES"])).rglob("*.jar"))

    javac = Path(os.environ["JAVA_HOME"]) / "bin/javac.exe"
    # Tests live in tests/, so every class here belongs in the mod. Only the entry point differs.
    other = "FabricMusic.java" if neo else "NeoForgeMusic.java"
    sources = [f for f in sorted(src.glob("*.java")) if f.name != other]
    out_jar = src / ("OTWMusic-NeoForge.jar" if neo else "OTWMusic.jar")

    with tempfile.TemporaryDirectory() as out:
        subprocess.run(
            [javac, "-encoding", "UTF-8", "-proc:none", "-cp", os.pathsep.join(map(str, libs)), "-d", out, *sources],
            check=True,
        )
        with zipfile.ZipFile(out_jar, "w", zipfile.ZIP_DEFLATED) as mod:
            if neo:
                version=json.loads((src/"fabric.mod.json").read_text())["version"]
                toml=(src/"neoforge.mods.toml").read_text(encoding="utf-8").replace("@VERSION@",version)
                write_zip_entry(mod,"META-INF/neoforge.mods.toml",toml.encode())
            else:
                write_zip_entry(mod, "fabric.mod.json", (src / "fabric.mod.json").read_bytes())
            write_zip_entry(mod, "otwmusic.mixins.json", (src / "otwmusic.mixins.json").read_bytes())
            write_zip_entry(mod, "assets/otwmusic/version.txt", json.loads((src / "fabric.mod.json").read_text())["version"].encode())
            for asset in sorted((src / "assets").rglob("*")):
                if asset.is_file() and asset.name != "air.ttf":
                    write_zip_entry(mod, str(asset.relative_to(src)), asset.read_bytes())
            for f in sorted(Path(out).rglob("*.class")):
                write_zip_entry(mod, str(f.relative_to(out)), f.read_bytes())
            with zipfile.ZipFile(tmp / "otwmp3.jar") as mp3:
                for n in sorted(mp3.namelist()):
                    if n.startswith("javazoom/jl/decoder/") and not n.endswith("/"):
                        write_zip_entry(mod, n, mp3.read(n))
            with zipfile.ZipFile(tmp / "otwflac-own.jar") as flac:
                for n in flac.namelist():
                    write_zip_entry(mod, n, flac.read(n))
            write_zip_entry(mod, "NOTICE-jFLAC.txt",
                b"jFLAC 1.5.2, relocated to otw.music.flac. LGPL 2 or later. libFLAC (C) 2000-2003 Josh Coalson. "
                b"Source: https://repo.maven.apache.org/maven2/org/jflac/jflac-codec/1.5.2/jflac-codec-1.5.2-sources.jar")
            with zipfile.ZipFile(tmp / "otwopus-own.jar") as opus:
                for n in opus.namelist():
                    write_zip_entry(mod, n, opus.read(n))
            write_zip_entry(mod, "NOTICE-Concentus.txt", (src / "NOTICE-Concentus.txt").read_bytes())
            write_zip_entry(
                mod,
                "NOTICE-JLayer.txt",
                b"JLayer 1.0.1 by JavaZoom, LGPL 2.1. Source: https://repo.maven.apache.org/maven2/javazoom/jlayer/1.0.1/jlayer-1.0.1-sources.jar",
            )
            write_zip_entry(
                mod,
                "NOTICE-LyricsPlus.txt",
                b"The card styles, lyric effects and lyrics in the world follow the ideas of LyricsPlus by FRK (MIT License),\n"
                b"https://www.curseforge.com/minecraft/mc-mods/lyrics\n"
                b"Fonts: SIL Open Font License, see assets/otwmusic/font.\n",
            )
    return out_jar



if __name__ == "__main__":
    for neo in (False, True):
        print(build_jar(neo))
