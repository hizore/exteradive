"""Validate and prepare the one opt-in document that goes to GitHub Pages."""

import argparse
import json
import re
from pathlib import Path

MAX_BYTES = 256 * 1024
MAX_PROFILES = 2048


def object_from_pairs(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("Duplicate catalog key")
    return result


def valid_id(value):
    return (isinstance(value, str) and re.fullmatch(r"[1-9][0-9]{0,18}", value)
            and int(value) <= 2**63 - 1)


def validate(document):
    if (not isinstance(document, dict) or document.keys() != {"schema", "profiles"}
            or type(document["schema"]) is not int or document["schema"] != 1):
        raise ValueError("Unsupported gradient schema")
    profiles = document["profiles"]
    if not isinstance(profiles, dict) or len(profiles) > MAX_PROFILES:
        raise ValueError("Invalid profiles object")
    for key, value in profiles.items():
        if not valid_id(key) or not isinstance(value, str) or len(value) > 80:
            raise ValueError("Invalid gradient entry")
        points = value.split(";")
        coordinates = set()
        if not (2 <= len(points) <= 4):
            raise ValueError("Expected two to four gradient points")
        for point in points:
            match = re.fullmatch(r"[0-9a-f]{6}:(0|[1-9][0-9]{0,3}):(0|[1-9][0-9]{0,3})", point)
            if not match:
                raise ValueError("Invalid gradient point")
            x, y = map(int, match.groups())
            if x > 1000 or y > 1000 or (x, y) in coordinates:
                raise ValueError("Duplicate or out-of-bounds gradient point")
            coordinates.add((x, y))
    return document


def read_catalog(path):
    with path.open("rb") as stream:
        data = stream.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES:
        raise ValueError("Gradient catalog is too large")
    return validate(json.loads(data.decode("utf-8"), object_pairs_hook=object_from_pairs))


def write_catalog(path, document):
    data = (json.dumps(validate(document), sort_keys=True, separators=(",", ":")) + "\n").encode("utf-8")
    if len(data) > MAX_BYTES:
        raise ValueError("Gradient catalog is too large")
    path.write_bytes(data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    subcommands = parser.add_subparsers(dest="action", required=True)
    for action in ("snapshot", "add", "remove"):
        command = subcommands.add_parser(action)
        command.add_argument("source", type=Path)
        command.add_argument("output", type=Path)
        if action != "snapshot":
            command.add_argument("--verified-user-id", required=True)
        if action == "add":
            command.add_argument("--export", type=Path, required=True)
    args = parser.parse_args()

    try:
        document = read_catalog(args.source)
        if args.action != "snapshot":
            user_id = args.verified_user_id
            if not valid_id(user_id):
                raise ValueError("Invalid verified user ID")
            if args.action == "add":
                entry = read_catalog(args.export)["profiles"]
                if entry.keys() != {user_id}:
                    raise ValueError("The export must match the one verified user")
                document["profiles"].update(entry)
            else:
                document["profiles"].pop(user_id, None)
        write_catalog(args.output, document)
    except (OSError, ValueError) as exc:
        # In CI, a rejected source must not be copied to the public artifact or logs.
        parser.exit(1, f"Catalog rejected ({type(exc).__name__}).\n")


if __name__ == "__main__":
    main()
