"""Run the pinned PyTorch FP32 reference on the complete frozen A14 gallery."""
import hashlib
import importlib.metadata
import json
from pathlib import Path
import platform
import time

import numpy as np
import torch
from PIL import Image, ImageOps
from safetensors import safe_open
from safetensors.torch import load_file
from tokenizers import Tokenizer
from transformers import CLIPVisionConfig, CLIPVisionModelWithProjection, CLIPImageProcessor, DistilBertConfig, DistilBertModel


def verify(path, expected):
    with path.open("rb") as source:
        assert hashlib.file_digest(source, "sha256").hexdigest() == expected, str(path)


def normalize(values):
    norm = np.linalg.norm(values)
    assert np.isfinite(values).all() and norm > 0
    return values / norm


def main():
    base = Path("evaluation/a14")
    for name, expected in json.loads((base / "frozen.json").read_text("utf8")).items():
        verify(base / name, expected)
    contract = json.loads(Path("docs/MODEL_CONTRACT.json").read_text("utf8"))
    image_source = Path("tmp/a05/source")
    text_source = Path("tmp/a06/source")
    required = [image_source / "model.safetensors", text_source / "model.safetensors", text_source / "2_Dense/model.safetensors"]
    assert all(path.is_file() for path in required), "Prepare the pinned A05/A06 checkpoints first"
    for weight in contract["weights"]:
        root = image_source if weight["repo"] == contract["selection"]["image_repository"] else text_source
        if root == image_source:
            path = root / "model.safetensors"
        else:
            path = root / weight["path"]
        if path.exists() and weight["path"].endswith("safetensors"):
            verify(path, weight["published_sha256"])
    for row in contract["source_files"]:
        if row["repo"] == contract["selection"]["text_repository"] and row["path"] in ("config.json", "tokenizer.json"):
            verify(text_source / row["path"], row["sha256"])
        if row["repo"] == contract["selection"]["image_repository"] and row["path"] in ("0_CLIPModel/config.json", "0_CLIPModel/preprocessor_config.json"):
            verify(image_source / Path(row["path"]).name, row["sha256"])
    images = list(map(json.loads, (base / "images.jsonl").read_text("utf8").splitlines()))
    queries = list(map(json.loads, (base / "queries.jsonl").read_text("utf8").splitlines()))
    torch.set_num_threads(2)
    torch.manual_seed(0)
    config = json.loads((image_source / "config.json").read_text("utf8"))
    vision_config = CLIPVisionConfig(**config["vision_config"])
    vision_config._attn_implementation = "eager"
    start = time.perf_counter()
    visual = CLIPVisionModelWithProjection(vision_config).eval().float()
    with safe_open(str(image_source / "model.safetensors"), framework="pt", device="cpu") as tensors:
        state = {key: tensors.get_tensor(key) for key in tensors.keys() if key.startswith(("vision_model.", "visual_projection."))}
        positions = state.pop("vision_model.embeddings.position_ids", None)
        if positions is not None:
            assert torch.equal(positions, visual.vision_model.embeddings.position_ids)
        visual.load_state_dict(state, strict=True)
    del state
    processor = CLIPImageProcessor.from_dict(json.loads((image_source / "preprocessor_config.json").read_text("utf8")))
    load_visual_ms = (time.perf_counter() - start) * 1000
    vectors = []
    timings = []
    for index, row in enumerate(images):
        path = Path("tmp/a14/images") / (row["image_id"] + ".jpg")
        verify(path, row["sha256"])
        start = time.perf_counter()
        with Image.open(path) as source:
            rgb = ImageOps.exif_transpose(source).convert("RGB")
            pixels = processor(images=rgb, return_tensors="pt")["pixel_values"].float()
        with torch.inference_mode():
            vector = visual(pixel_values=pixels).image_embeds.numpy()[0]
        vectors.append(normalize(vector))
        timings.append(dict(phase="desktop_fp32_image", image_id=row["image_id"], duration_ms=(time.perf_counter()-start)*1000))
        if (index + 1) % 25 == 0:
            print(f"Encoded {index+1}/200 images", flush=True)
    del visual
    config = DistilBertConfig.from_json_file(str(text_source / "config.json"))
    config._attn_implementation = "eager"
    start = time.perf_counter()
    text_model = DistilBertModel(config).eval().float()
    text_model.load_state_dict(load_file(str(text_source / "model.safetensors")), strict=True)
    dense = load_file(str(text_source / "2_Dense/model.safetensors"))["linear.weight"]
    tokenizer = Tokenizer.from_file(str(text_source / "tokenizer.json"))
    tokenizer.enable_truncation(max_length=128)
    load_text_ms = (time.perf_counter() - start) * 1000
    matrix = np.stack(vectors)
    runs = []
    for query in queries:
        start = time.perf_counter()
        encoded = tokenizer.encode(query["text"])
        ids = torch.tensor([encoded.ids], dtype=torch.long)
        mask = torch.ones_like(ids)
        with torch.inference_mode():
            hidden = text_model(input_ids=ids, attention_mask=mask).last_hidden_state
            expanded = mask.unsqueeze(-1).float()
            pooled = (hidden * expanded).sum(1) / expanded.sum(1).clamp(min=1e-9)
            vector = normalize(torch.nn.functional.linear(pooled, dense).numpy()[0])
        scores = np.clip(matrix @ vector, -1, 1)
        order = sorted(range(len(images)), key=lambda i: (-float(scores[i]), images[i]["image_id"]))
        timings.append(dict(phase="desktop_fp32_query_and_rank", query_id=query["query_id"], duration_ms=(time.perf_counter()-start)*1000))
        for rank, i in enumerate(order, 1):
            runs.append(dict(method_id="B1", query_id=query["query_id"], image_id=images[i]["image_id"], rank=rank, similarity=float(scores[i])))
    output = Path("tmp/a15")
    output.mkdir(exist_ok=True, parents=True)
    (output / "B1_runs.jsonl").write_text("".join(json.dumps(r) + "\n" for r in runs), "utf8")
    environment = dict(model_weights=contract["weights"], data_hashes=json.loads((base / "frozen.json").read_text("utf8")), device="desktop CPU", platform=platform.platform(), threads=2, images=200, queries=45,
                       visual_load_ms=load_visual_ms, text_load_ms=load_text_ms,
                       packages={name: importlib.metadata.version(name) for name in ("torch","transformers","tokenizers","safetensors","numpy","Pillow")})
    (output / "B1_environment.json").write_text(json.dumps(environment, indent=2), "utf8")
    result_dir = Path("evaluation/a15")
    result_dir.mkdir(exist_ok=True, parents=True)
    (result_dir / "B1_environment.json").write_text(json.dumps(environment, indent=2), "utf8")
    (output / "B1_timings.jsonl").write_text("".join(json.dumps(r) + "\n" for r in timings), "utf8")
    print("Complete: 200 FP32 images, 45 queries, 9000 ranks", flush=True)


if __name__ == "__main__":
    main()
