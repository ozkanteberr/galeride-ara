"""Prepare the frozen XM3600 sample without running retrieval models."""
import argparse
import csv
import hashlib
import io
import json
from pathlib import Path
import random
import tarfile
import zipfile
from PIL import Image

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=Path("tmp/a14"))
    parser.add_argument("--output", type=Path, default=Path("evaluation/a14"))
    args = parser.parse_args()
    output = args.output
    output.mkdir(parents=True, exist_ok=True)
    attributions = {r["ImageID"]: r for r in csv.DictReader((args.source / "image_attributions.csv").open(encoding="utf8"))}
    with zipfile.ZipFile(args.source / "captions.zip") as archive:
        captions = {r["image/key"]: r["tr"]["caption"] for r in map(json.loads, archive.open("captions.jsonl"))}
    selected = random.Random(42).sample(sorted(attributions), 200)
    selection_file = output / "selected_ids.json"
    if selection_file.exists():
        assert json.loads(selection_file.read_text("utf8")) == selected, "Frozen selection changed"
    selection_file.write_text(json.dumps(selected, indent=2), "utf8")
    local = args.source / "images"
    local.mkdir(exist_ok=True)
    with tarfile.open(args.source / "images.tgz", "r:gz") as archive:
        for member in archive:
            image_id = Path(member.name).stem
            if image_id in selected and member.isfile():
                with archive.extractfile(member) as source:
                    (local / (image_id + ".jpg")).write_bytes(source.read())
    records = []
    seen = set()
    for image_id in selected:
        file = local / (image_id + ".jpg")
        data = file.read_bytes()
        digest = hashlib.sha256(data).hexdigest()
        assert digest not in seen, "Duplicate image bytes"
        seen.add(digest)
        with Image.open(io.BytesIO(data)) as image:
            image.load()
            width, height = image.size
        row = attributions[image_id]
        assert row["License"] and row["Author"] and row["OriginalURL"]
        records.append(dict(image_id=image_id, sha256=digest, size_bytes=len(data),
                            width=width, height=height, source_url=row["OriginalURL"],
                            landing_url=row["OriginalLandingURL"], license=row["License"],
                            author=row["Author"], title=row["Title"], turkish_captions=captions[image_id]))
    (output / "images.jsonl").write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in records), "utf8")
    print("Verified 200 unique images, captions and attribution records")

if __name__ == "__main__":
    main()
