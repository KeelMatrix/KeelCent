"""Generate KeelCent's offline notice asset from a resolved Gradle runtime report.

Uses only Python's standard library and the local Gradle cache. No downloads or
inspection of project configuration, build outputs or user records.
"""
from argparse import ArgumentParser
from collections import defaultdict
from io import BytesIO
import json
import os
from pathlib import Path
import re
from xml.etree import ElementTree
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
ASSET = ROOT / "app/src/main/assets/THIRD_PARTY_NOTICES.txt"
CACHE = Path(os.getenv("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
TERMS = {
    "BSD-3-Clause": "BSD-3-Clause",
    "MIT license": "MIT",
    "Go License": "LicenseRef-Go-2009",
    "Android Software Development Kit License": "LicenseRef-Android-SDK",
    "Play Core Software Development Kit Terms of Service": "LicenseRef-Play-Core",
    "Play Integrity API Terms of Service": "LicenseRef-Play-Integrity",
}


def graph(report):
    active = False
    result = set()
    for line in report.read_text(encoding="utf-8-sig").splitlines():
        if re.match(r"^\w+RuntimeClasspath - ", line):
            active = True
        elif not line.strip():
            active = False
        elif active and "--- " in line and "(c)" not in line:
            match = re.search(r"--- ([\w.-]+):([\w.-]+)(?::(\S+))?(?: -> (\S+))?(?: \(\*\))?$", line)
            if not match:
                raise ValueError("Unrecognized or unresolved Gradle dependency")
            group, artifact, version, actual = match.groups()
            result.add((group, artifact, actual or version))
    if not result or not any(group == "com.google.firebase" for group, _, _ in result):
        raise ValueError("Expected a complete KeelCent runtime dependency report")
    return result


def directory(module):
    if not all(re.fullmatch(r"[\w-][\w.-]*", part or "") for part in module):
        raise ValueError("Invalid module coordinate")
    return CACHE.joinpath(*module)


def licenses(module, depth=0):
    poms = list(directory(module).glob("*/*.pom"))
    if len(poms) != 1 or depth > 5:
        raise ValueError(f"Check cached POM for {module}")
    project = ElementTree.parse(poms[0])
    declarations = set()
    for item in project.findall("{*}licenses/{*}license"):
        name = item.findtext("{*}name", "").strip()
        if "apache" in name.lower() and "2.0" in name:
            declarations.add("Apache-2.0")
        elif name in TERMS:
            declarations.add(TERMS[name])
        else:
            raise ValueError(f"Review license declaration for {module}")
    if declarations:
        return declarations
    parent = project.find("{*}parent")
    if parent is None:
        raise ValueError(f"No license for {module}")
    return licenses(tuple(parent.findtext("{*}" + name) for name in ("groupId", "artifactId", "version")), depth + 1)


def notice_texts(archive, component, nested=False):
    paths = set(archive.namelist())
    if "third_party_licenses.json" in paths:
        blob = archive.read("third_party_licenses.txt")
        for name, location in json.loads(archive.read("third_party_licenses.json")).items():
            start = location["start"]
            end = start + location["length"]
            if not 0 <= start < end <= len(blob):
                raise ValueError(f"Invalid notice offsets in {component}")
            yield name, blob[start:end].decode("utf-8")
    for path in sorted(paths):
        if not nested and path.endswith(".jar"):
            with ZipFile(BytesIO(archive.read(path))) as child:
                yield from notice_texts(child, component, True)
        elif re.search(r"(?i)(^|/)(license|notice|copying)(?:\.(?:md|txt))?$", path):
            data = archive.read(path)
            if "third_party_licenses.txt" in paths and data == archive.read("third_party_licenses.txt"):
                continue
            yield component, data.decode("utf-8")


def normalize(text):
    return "\n".join(line.rstrip() for line in text.replace("\f", "\n").splitlines()).strip()


def generate(modules):
    declarations = defaultdict(list)
    names = defaultdict(set)
    apache = normalize((ROOT / "LICENSE").read_text(encoding="utf-8"))
    apache_terms = " ".join(apache.split()).split(" APPENDIX:")[0]
    names[apache].add("Apache-2.0")
    archives = 0
    for module in sorted(modules):
        component = ":".join(module)
        for label in licenses(module):
            declarations[label].append(component)
        before = archives
        for path in sorted(directory(module).glob("*/*")):
            if path.suffix not in (".jar", ".aar") or path.stem.endswith(("-sources", "-javadoc")):
                continue
            archives += 1
            with ZipFile(path) as archive:
                for name, raw in notice_texts(archive, component):
                    body = normalize(raw)
                    if not body or "\x00" in body:
                        raise ValueError(f"Invalid notice in {component}")
                    if " ".join(body.split()) in (apache_terms, " ".join(apache.split())):
                        body = apache
                    names[body].add(name)
        if before == archives and not module[1].endswith("-bom"):
            # Multiplatform components often resolve to an Android or JVM child.
            metadata = list(directory(module).glob("*/*.module"))
            if len(metadata) != 1:
                raise ValueError(f"Missing cached artifact for {component}. Build both APKs first.")
            variants = json.loads(metadata[0].read_bytes())["variants"]
            if not any("available-at" in v for v in variants) and any(v.get("files") for v in variants):
                raise ValueError(f"Missing cached binary for {component}. Build both APKs first.")

    # RE2/J 1.6 declares the Go license but its JAR omits the text. The identical
    # 2009 terms are included in the Google SDK's nested Cronet notices.
    if "LicenseRef-Go-2009" in declarations:
        cronet = next(text for text, labels in names.items() if "Cronet" in labels)
        begin = cronet.index("Copyright (c) 2009 The Go Authors.")
        end = cronet.index("OF THE POSSIBILITY OF SUCH DAMAGE.", begin)
        names[cronet[begin:end + len("OF THE POSSIBILITY OF SUCH DAMAGE.")]].add("RE2/J — LicenseRef-Go-2009")

    required = {"Animal Sniffer", "Protocol Buffers for Java", "Android SDK Platforms",
                "Play Core Software Development Kit", "Play Integrity API Terms of Service"}
    if not required.issubset(set().union(*names.values())):
        raise ValueError("Missing third-party notices. Check downloaded AARs and review the runtime graph.")
    sections = ["KeelCent\nThird-party notices", "Runtime module declarations (including platform metadata)"]
    for label, components in sorted(declarations.items()):
        sections.append("\n".join((label, *components)))
    sections.append("License texts and acknowledgements")
    for body, labels in sorted(names.items(), key=lambda item: (sorted(item[1]), item[0])):
        sections.append("\n".join(sorted(labels)) + "\n\n" + body)
    print(f"{len(modules)} modules, {archives} cached archives, {len(names)} notice groups")
    return "\n\n".join(sections) + "\n"


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("reports", type=Path, nargs="+")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    generated = generate(set().union(*(graph(path) for path in args.reports)))
    if args.check:
        if generated != ASSET.read_text(encoding="utf-8"):
            raise SystemExit("Third-party notices are out of date")
    else:
        ASSET.parent.mkdir(parents=True, exist_ok=True)
        ASSET.write_bytes(generated.encode("utf-8"))
