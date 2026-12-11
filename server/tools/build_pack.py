#!/usr/bin/env python3
"""Assemble the KoineMC server pack and the friends' client pack from server/pack.json.

Outputs (in --out, default dist/):
  server-pack.tar.gz          mods/ for the server + pack-info.json
  KoineMC-friends-MultiMC.zip MultiMC / Prism Launcher instance (import the zip)
  <resource pack>.zip         the KoineMC resource pack (the server offers it to players)
  pack-info.json              what went in, with versions and the resource pack sha1

Koine mod jars and the resource pack are taken from server/jars/ (for each mod name the
newest version wins). Third-party mods come from Modrinth.

Usage: build_pack.py --tag pack-20261211-0100 [--repo matt3214/KoineMC] [--address host]
       build_pack.py --tag main@abc1234 --server-only --rp-base https://raw.githubusercontent.com/.../server/jars/
"""
import argparse
import hashlib
import io
import json
import os
import re
import shutil
import struct
import tarfile
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
UA = {"User-Agent": "koinemc-pack-builder"}


def get(url, accept=None):
    headers = dict(UA)
    if accept:
        headers["Accept"] = accept
    token = os.environ.get("GITHUB_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        headers["Authorization"] = f"Bearer {token}"
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=120) as r:
        return r.read()


def version_key(v):
    return [int(x) if x.isdigit() else x for x in re.split(r"[.\-]", v)]


def koine_jars(jar_dir, wanted):
    """Return {mod name: (version, path)} with the newest local version of each mod."""
    best = {}
    for f in Path(jar_dir).glob("koine-*.jar"):
        m = re.match(r"^(koine-[a-z]+)-(\d+(?:\.\d+)*)\+mc[\d.]+\.jar$", f.name)
        if not m or m.group(1) not in wanted:
            continue
        name, ver = m.groups()
        if name not in best or version_key(ver) > version_key(best[name][0]):
            best[name] = (ver, f)
    missing = [n for n, side in wanted.items() if side != "off" and n not in best]
    if missing:
        raise SystemExit(f"{jar_dir} has no jar for: {', '.join(missing)}")
    return best


def modrinth_file(project, version, mc, loader="fabric"):
    q = f"game_versions=%5B%22{mc}%22%5D&loaders=%5B%22{loader}%22%5D"
    versions = json.loads(get(f"https://api.modrinth.com/v2/project/{project}/version?{q}"))
    for v in versions:
        if version in ("latest", v["version_number"]):
            f = next((f for f in v["files"] if f.get("primary")), v["files"][0])
            return v["version_number"], f["filename"], f["url"], f["hashes"]["sha1"]
    raise SystemExit(f"modrinth: {project} {version} not found for {mc}")


def nbt_servers_dat(name, ip):
    """Uncompressed NBT: {servers: [{name, ip, acceptTextures: 1}]}."""
    def s(x):
        b = x.encode("utf-8")
        return struct.pack(">H", len(b)) + b

    entry = (b"\x08" + s("name") + s(name) + b"\x08" + s("ip") + s(ip)
             + b"\x01" + s("acceptTextures") + b"\x01" + b"\x00")
    return b"\x0a" + s("") + b"\x09" + s("servers") + b"\x0a" + struct.pack(">i", 1) + entry + b"\x00"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tag", required=True, help="release tag this pack will be published under")
    ap.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", "matt3214/KoineMC"))
    ap.add_argument("--address", default=os.environ.get("SERVER_ADDRESS") or None)
    ap.add_argument("--pack", default=str(HERE.parent / "pack.json"))
    ap.add_argument("--out", default="dist")
    ap.add_argument("--rp-base", default=None,
                    help="URL prefix the server offers the resource pack from (default: the release)")
    ap.add_argument("--server-only", action="store_true", help="skip the client zip")
    args = ap.parse_args()

    cfg = json.loads(Path(args.pack).read_text(encoding="utf-8"))
    mc = cfg["minecraft"]
    address = args.address or cfg["server"]["address"]
    out = Path(args.out)
    shutil.rmtree(out, ignore_errors=True)
    server_mods, client_mods = out / "work/server/mods", out / "work/client/mods"
    server_mods.mkdir(parents=True)
    client_mods.mkdir(parents=True)

    info = {"tag": args.tag, "minecraft": mc, "fabric_loader": cfg["fabric_loader"],
            "address": address, "mods": []}

    def place(filename, data, side, source, version):
        if side in ("both", "server"):
            (server_mods / filename).write_bytes(data)
        if side in ("both", "client"):
            (client_mods / filename).write_bytes(data)
        info["mods"].append({"file": filename, "side": side, "source": source, "version": version})
        print(f"  {side:6} {filename}")

    print("Koine mods:")
    jar_dir = Path(args.pack).parent / "jars"
    best = koine_jars(jar_dir, cfg["koine_mods"])
    for name, side in cfg["koine_mods"].items():
        if side == "off":
            continue
        ver, path = best[name]
        place(path.name, path.read_bytes(), side, "koine", ver)

    print("Modrinth mods:")
    for m in cfg["modrinth"]:
        if m["side"] == "off" or (args.server_only and m["side"] == "client"):
            continue
        ver, fname, url, sha1 = modrinth_file(m["project"], m["version"], mc)
        data = get(url)
        if hashlib.sha1(data).hexdigest() != sha1:
            raise SystemExit(f"sha1 mismatch for {fname}")
        place(fname, data, m["side"], "modrinth", ver)

    rp_name = cfg["resource_pack"]
    rp = (jar_dir / rp_name).read_bytes()
    (out / rp_name).write_bytes(rp)
    info["resource_pack"] = {
        "file": rp_name,
        "sha1": hashlib.sha1(rp).hexdigest(),
        "url": (args.rp_base or f"https://github.com/{args.repo}/releases/download/{args.tag}/") + rp_name,
    }
    info["server"] = {k: v for k, v in cfg["server"].items() if k != "address"}

    (out / "pack-info.json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
    shutil.copy(out / "pack-info.json", out / "work/server/pack-info.json")

    # Server tarball: mods/ + pack-info.json
    with tarfile.open(out / "server-pack.tar.gz", "w:gz") as tar:
        tar.add(out / "work/server", arcname=".")

    if args.server_only:
        shutil.rmtree(out / "work")
        print(f"Wrote {out}/server-pack.tar.gz")
        return

    # Client: MultiMC/Prism instance zip
    c = cfg["client"]
    root = c["name"] + "/"
    mmc_pack = {"formatVersion": 1, "components": [
        {"uid": "net.minecraft", "version": mc, "important": True},
        {"uid": "net.fabricmc.intermediary", "version": mc, "dependencyOnly": True},
        {"uid": "net.fabricmc.fabric-loader", "version": cfg["fabric_loader"]},
    ]}
    instance_cfg = "\n".join([
        "InstanceType=OneSix", f"name={c['name']}", "iconKey=default",
        "OverrideMemory=true", f"MaxMemAlloc={c['memory_mb']}", "MinMemAlloc=2048",
        "JoinServerOnLaunch=false", f"JoinServerOnLaunchAddress={address}", "",
    ])
    opts = dict(c.get("options", {}))
    opts["resourcePacks"] = json.dumps(["vanilla", f"file/{rp_name}"], separators=(",", ":"))
    options_txt = "".join(f"{k}:{v}\n" for k, v in opts.items())
    zpath = out / "KoineMC-friends-MultiMC.zip"
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr(root + "instance.cfg", instance_cfg)
        z.writestr(root + "mmc-pack.json", json.dumps(mmc_pack, indent=2))
        z.writestr(root + ".minecraft/options.txt", options_txt)
        z.writestr(root + ".minecraft/servers.dat", nbt_servers_dat("KoineMC", address))
        z.writestr(root + ".minecraft/resourcepacks/" + rp_name, rp)
        for jar in sorted(client_mods.iterdir()):
            z.write(jar, root + ".minecraft/mods/" + jar.name)
        z.writestr(root + "README.txt", (
            "KoineMC friends pack\n\n"
            "1. Install Prism Launcher (prismlauncher.org) or MultiMC and sign in with your Microsoft account.\n"
            "2. Add Instance > Import > choose this zip.\n"
            f"3. Launch, then Multiplayer > KoineMC ({address}).\n"
            "The game starts in Koine Greek. Hold Left Alt + E to peek at English (Koine Lens).\n"))

    shutil.rmtree(out / "work")
    print(f"Wrote {out}/: server-pack.tar.gz, {zpath.name}, {rp_name}, pack-info.json")


if __name__ == "__main__":
    main()
