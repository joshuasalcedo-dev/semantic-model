#!/usr/bin/env python3
"""Compacts a Schema.org release into the resource the tool bundles.

    python build_vocabulary.py schemaorg-current-https.jsonld 30.1 ../../core/src/main/resources/io/joshuasalcedo/semantic/schemaorg.json

Get the input from a pinned release, not "latest":
    https://raw.githubusercontent.com/schemaorg/schemaorg/main/data/releases/30.1/schemaorg-current-https.jsonld

Only needed when moving to another release; the tool itself never downloads anything.
"""
import hashlib
import json
import re
import sys

source, revision, target = sys.argv[1:4]
raw = open(source, "rb").read()
graph = json.loads(raw)["@graph"]


def ids(value):
    items = value if isinstance(value, list) else [value] if value else []
    return [i["@id"][7:] for i in items if isinstance(i, dict) and i.get("@id", "").startswith("schema:")]


def text(value):
    value = value.get("@value", "") if isinstance(value, dict) else value or ""
    value = re.sub(r"\[\[([^\]]+)\]\]", r"\1", value)
    value = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", value)
    return re.sub(r"\s+", " ", value.replace("\\n", " ")).strip()


types, properties, members = {}, {}, {}
for node in graph:
    if not node["@id"].startswith("schema:"):
        continue
    name = node["@id"][7:]
    kinds = node["@type"] if isinstance(node["@type"], list) else [node["@type"]]
    entry = {"d": text(node.get("rdfs:comment"))}
    if ids(node.get("schema:supersededBy")):
        entry["s"] = ids(node["schema:supersededBy"])[0]
    if "rdfs:Class" in kinds:
        entry["p"] = ids(node.get("rdfs:subClassOf"))
        if "schema:DataType" in kinds:
            entry["t"] = True
        types[name] = entry
    elif "rdf:Property" in kinds:
        entry["o"] = sorted(ids(node.get("schema:domainIncludes")))
        entry["r"] = sorted(ids(node.get("schema:rangeIncludes")))
        if ids(node.get("schema:inverseOf")):
            entry["i"] = ids(node["schema:inverseOf"])[0]
        properties[name] = entry
    else:
        entry["e"] = [k[7:] for k in kinds if k.startswith("schema:")]
        members[name] = entry

out = {"source": "https://schema.org", "version": revision, "sha256": hashlib.sha256(raw).hexdigest(),
       "types": dict(sorted(types.items())), "properties": dict(sorted(properties.items())),
       "members": dict(sorted(members.items()))}
with open(target, "w", encoding="utf-8", newline="\n") as f:
    json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
print(len(types), "types,", len(properties), "properties,", len(members), "enumeration members")
