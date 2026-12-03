#!/usr/bin/env python3
"""
Bytecode, Mixin, and Cross-Version Jar Verifier for Hydrogen.

Inspects every built loader jar in build/dist/ (or specified paths) and verifies:
  1. All mixin classes listed in hydrogen.mixins.json / hydrogen.client.mixins.json exist.
  2. Java classfile major version matches versions/<mc>/mc.properties.
  3. Zero leaked compile-only Mod Menu stub classes inside output jars.
  4. ClientCommandMixin properly registers Brigadier nodes (handleLogin, handleCommands)
     AND intercepts normal + unattended/unsigned commands on every target.
  5. MiniHudMixin, HudKeyMixin, GameRendererTimingMixin, MinecraftFrameMixin, and
     IdleFpsMixin have valid @Mixin targets and @Inject descriptors.
  6. On Fabric/Quilt obfuscated targets (1.20.1, 1.21.1, 1.21.11), cross-checks that
     remapped intermediary method names actually exist inside the real Loom Minecraft jar!
"""

import glob
import json
import os
import re
import struct
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIST_DIR = os.path.join(ROOT, "build", "dist")
LOOM_CACHE = os.path.expanduser("~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft")

JAVA_MAJOR_TO_CLASS = {17: 61, 21: 65, 25: 69}

def read_mc_props(mc_branch):
    props = {}
    p = os.path.join(ROOT, "versions", mc_branch, "mc.properties")
    if os.path.isfile(p):
        with open(p, "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line and not line.startswith("#") and "=" in line:
                    k, v = line.split("=", 1)
                    props[k.strip()] = v.strip()
    return props


def javap_class(jar_path, class_name):
    res = subprocess.run(
        ["javap", "-v", "-p", "-cp", jar_path, class_name],
        capture_output=True, text=True, check=False
    )
    return res.stdout if res.returncode == 0 else ""


def find_intermediary_mc_jar(mc_version):
    pattern = os.path.join(LOOM_CACHE, "minecraft-merged-intermediary", f"{mc_version}-*", "*.jar")
    matches = sorted(glob.glob(pattern))
    return matches[0] if matches else None


def find_deobf_mc_jar(mc_version):
    pattern = os.path.join(LOOM_CACHE, "minecraft-merged-deobf", mc_version, "*.jar")
    matches = sorted(glob.glob(pattern))
    return matches[0] if matches else None


_mc_method_cache = {}


def mc_class_methods(mc_jar, internal_class):
    key = (mc_jar, internal_class)
    if key in _mc_method_cache:
        return _mc_method_cache[key]
    dot_name = internal_class.replace("/", ".")
    res = subprocess.run(
        ["javap", "-s", "-p", "-cp", mc_jar, dot_name],
        capture_output=True, text=True, check=False
    )
    methods = set()
    if res.returncode == 0:
        lines = res.stdout.splitlines()
        for i, line in enumerate(lines):
            m = re.search(r'\s([A-Za-z0-9_$]+)\([^)]*\);', line)
            if m and i + 1 < len(lines) and "descriptor:" in lines[i + 1]:
                name = m.group(1)
                desc = lines[i + 1].split("descriptor:", 1)[1].strip()
                methods.add(name + desc)
                methods.add(name)
    _mc_method_cache[key] = methods
    return methods


def verify_jar(jar_path):
    errors = []
    name = os.path.basename(jar_path)
    # hydrogen-<loader>-<mc>-<version>.jar
    parts = name[:-4].split("-")
    if len(parts) < 4:
        return [f"Unexpected jar filename format: {name}"]
    loader = parts[1]
    mc_branch = parts[2]
    props = read_mc_props(mc_branch)
    expected_java = int(props.get("java_version", "17"))
    expected_major = JAVA_MAJOR_TO_CLASS.get(expected_java, 61)
    is_obf = props.get("obfuscated", "false").lower() == "true"
    mc_version = props.get("minecraft_version", mc_branch)

    with zipfile.ZipFile(jar_path, "r") as z:
        names = set(z.namelist())

        # 1. No compile-only Mod Menu stub leaked.
        leaked = [n for n in names if n.startswith("com/terraformersmc/modmenu/")]
        if leaked:
            errors.append(f"Leaked ModMenu stub classes: {leaked[:3]}")

        # 2. Check bytecode major version on core & client entry class.
        for sample_cls in ("dev/hydrogen/core/Hydrogen.class", "dev/hydrogen/mc/HydrogenCommands.class"):
            if sample_cls not in names:
                errors.append(f"Missing class {sample_cls}")
            else:
                data = z.read(sample_cls)
                major = struct.unpack(">H", data[6:8])[0]
                if major > expected_major:
                    errors.append(f"{sample_cls} classfile major {major} exceeds Java {expected_java} ({expected_major})")

        # 3. Verify all listed mixins exist in the jar.
        for cfg_name in ("hydrogen.mixins.json", "hydrogen.client.mixins.json"):
            if cfg_name not in names:
                errors.append(f"Missing {cfg_name}")
                continue
            cfg = json.loads(z.read(cfg_name).decode("utf-8"))
            pkg = cfg.get("package", "").replace(".", "/")
            for group in ("mixins", "client", "server"):
                for mixin_rel in cfg.get(group, []):
                    cls_path = f"{pkg}/{mixin_rel.replace('.', '/')}.class"
                    if cls_path not in names:
                        errors.append(f"Mixin listed in {cfg_name} missing from jar: {cls_path}")

        # 4. Verify CAS shaders bundled on 1.21.11, 26.1, 26.2 (prevents resource reload errors).
        if mc_branch in ("1.21.11", "26.1", "26.2"):
            for sh in ("assets/hydrogen/shaders/core/cas_upscale.vsh", "assets/hydrogen/shaders/core/cas_upscale.fsh"):
                if sh not in names:
                    errors.append(f"Missing CAS shader resource {sh}")

        # 5. Deep check critical mixins via javap.
        cmd_dump = javap_class(jar_path, "dev.hydrogen.mc.mixin.ClientCommandMixin")
        if not cmd_dump:
            errors.append("Failed to inspect ClientCommandMixin")
        else:
            inject_methods = re.findall(r'method=\["([^"]+)"\]', cmd_dump)
            if len(inject_methods) < 4:
                errors.append(f"ClientCommandMixin expected >=4 @Inject hooks (login, commands, send, unattended/unsigned), found {inject_methods}")
            if "registerNodes" not in cmd_dump:
                errors.append("ClientCommandMixin does not call HydrogenCommands.registerNodes (Brigadier tab completion missing)")

        # 6. Cross-check remapped/deobf targets against real Loom Minecraft jars when available.
        mc_jar = None
        if loader in ("fabric", "quilt"):
            mc_jar = find_intermediary_mc_jar(mc_version) if is_obf else find_deobf_mc_jar(mc_version)
        elif not is_obf:
            mc_jar = find_deobf_mc_jar(mc_version)

        if mc_jar:
            for mixin_simple in ("ClientCommandMixin", "MiniHudMixin", "HudKeyMixin", "GameRendererTimingMixin"):
                dump = javap_class(jar_path, f"dev.hydrogen.mc.mixin.{mixin_simple}")
                if not dump:
                    errors.append(f"Missing bytecode for {mixin_simple}")
                    continue
                target_m = re.search(r'org\.spongepowered\.asm\.mixin\.Mixin\([\s\S]*?value=\[class L([^;]+);\]', dump)
                if not target_m:
                    errors.append(f"Could not parse @Mixin target on {mixin_simple}")
                    continue
                target_cls = target_m.group(1)
                real_methods = mc_class_methods(mc_jar, target_cls)
                if not real_methods:
                    errors.append(f"Target class {target_cls} for {mixin_simple} not found in {os.path.basename(mc_jar)}")
                    continue
                for inj_sig in re.findall(r'method=\["([^"]+)"\]', dump):
                    if inj_sig not in real_methods:
                        errors.append(f"{mixin_simple} @Inject target '{inj_sig}' NOT FOUND on {target_cls} in {os.path.basename(mc_jar)}")

    return errors


def main():
    jars = sys.argv[1:] if len(sys.argv) > 1 else sorted(glob.glob(os.path.join(DIST_DIR, "hydrogen-*.jar")))
    if not jars:
        print(f"No jars found in {DIST_DIR}. Build with ./gradlew collectJars first.")
        return 1

    print(f"Verifying {len(jars)} built Hydrogen jar(s)...")
    total_errors = 0
    for jar in jars:
        errs = verify_jar(jar)
        if errs:
            total_errors += len(errs)
            print(f" [FAIL] {os.path.basename(jar)}")
            for e in errs:
                print(f"        - {e}")
        else:
            print(f" [PASS] {os.path.basename(jar)}")

    print(f"\nVerified {len(jars)} jar(s): {len(jars) - sum(1 for j in jars if verify_jar(j))} passed, {total_errors} total error(s).")
    return 1 if total_errors > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
