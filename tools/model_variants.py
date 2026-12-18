"""Build and compare mobile model variants on the frozen A14 evaluation set (desktop ONNX Runtime).

Steps (each is optional and cached under tmp/variants):
  quantize   build INT8 visual models from the pinned FP32 export
  encode     encode the 200 images with each visual variant and the 45 queries with the text model
  score      report vector agreement with FP32 and retrieval metrics per variant

The preprocessing mirrors the Android pipeline: EXIF transpose, alpha over white, Pillow BICUBIC to a
224 shortest edge, centre crop, CLIP mean/std. The optional "sampled" decoder simulates Android's
power-of-two decode sampling on a 6x upscaled copy, which is how a large camera photo reaches the app.
"""
import argparse
import csv
import hashlib
import json
import math
from pathlib import Path

import numpy as np
from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "evaluation/a14"
WORK = ROOT / "tmp/variants"
VISUAL_FP32 = ROOT / "tmp/a05/clip_vit_b32_visual_fp32.onnx"
TEXT = ROOT / "tmp/a06/source/onnx/model_quint8_avx2.onnx"
DENSE = ROOT / "tmp/a06/clip_multilingual_dense.f32"
TOKENIZER = ROOT / "tmp/a06/source/tokenizer.json"
IMAGES = ROOT / "tmp/a14/images"
MEAN = np.array([0.48145466, 0.4578275, 0.40821073], dtype=np.float32)
STD = np.array([0.26862954, 0.26130258, 0.27577711], dtype=np.float32)
TARGET_SHORT_EDGE = 448


def visual_variants():
    return {
        "fp32": VISUAL_FP32,
        "int8_u8u8_channel": WORK / "visual_int8_u8u8_channel.onnx",
        "int8_u8u8_tensor": WORK / "visual_int8_u8u8_tensor.onnx",
        "int8_constb": WORK / "visual_int8_constb.onnx",
        "fp16_weights": WORK / "visual_fp16w.onnx",
    }


def quantize():
    from onnxruntime.quantization import QuantType, quantize_dynamic
    WORK.mkdir(parents=True, exist_ok=True)
    for name, per_channel in (("int8_u8u8_channel", True), ("int8_u8u8_tensor", False)):
        output = visual_variants()[name]
        if output.exists():
            continue
        # U8U8 keeps x86 and ARM integer paths numerically aligned (see the A06 diagnostic).
        quantize_dynamic(VISUAL_FP32, output, weight_type=QuantType.QUInt8, per_channel=per_channel,
                         op_types_to_quantize=["MatMul", "Gemm"])
        print("built", output.name, output.stat().st_size)


def to_rgb(image):
    image = ImageOps.exif_transpose(image)
    if image.mode in ("RGBA", "LA", "P"):
        rgba = image.convert("RGBA")
        background = Image.new("RGBA", rgba.size, (255, 255, 255, 255))
        image = Image.alpha_composite(background, rgba)
    return image.convert("RGB")


def tensor(image):
    width, height = image.size
    short = min(width, height)
    size = (224, int(224 * height / short)) if width <= height else (int(224 * width / short), 224)
    image = image.resize(size, Image.Resampling.BICUBIC)
    left, top = (size[0] - 224) // 2, (size[1] - 224) // 2
    image = image.crop((left, top, left + 224, top + 224))
    array = (np.asarray(image, dtype=np.float32) / 255.0 - MEAN) / STD
    return array.transpose(2, 0, 1)


def sample_size(width, height):
    sample = 1
    while min(width, height) // (sample * 2) >= TARGET_SHORT_EDGE:
        sample *= 2
    return sample


def load(path, decoder):
    image = to_rgb(Image.open(path))
    if decoder == "full":
        return image
    large = image.resize((image.width * 6, image.height * 6), Image.Resampling.BICUBIC)
    if decoder == "large_full":
        return large
    sample = sample_size(*large.size)
    return large.reduce(sample)


def image_ids():
    return [json.loads(line)["image_id"] for line in (DATA / "images.jsonl").read_text("utf8").splitlines()]


def encode_images(name, model_path, decoder):
    import onnxruntime as ort
    output = WORK / f"images_{name}_{decoder}.npy"
    if output.exists():
        return np.load(output)
    session = ort.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])
    vectors = []
    ids = image_ids()
    for start in range(0, len(ids), 16):
        batch = np.stack([tensor(load(IMAGES / f"{i}.jpg", decoder)) for i in ids[start:start + 16]])
        vectors.append(session.run(["image_features"], {"pixel_values": batch})[0])
    vectors = np.concatenate(vectors)
    vectors /= np.linalg.norm(vectors, axis=1, keepdims=True)
    WORK.mkdir(parents=True, exist_ok=True)
    np.save(output, vectors)
    return vectors


class TextEncoder:
    def __init__(self):
        import onnxruntime as ort
        from tokenizers import Tokenizer
        self.tokenizer = Tokenizer.from_file(str(TOKENIZER))
        self.tokenizer.no_padding()
        self.tokenizer.enable_truncation(128)
        self.session = ort.InferenceSession(str(TEXT), providers=["CPUExecutionProvider"])
        self.dense = np.fromfile(DENSE, dtype="<f4").reshape(512, 768)

    def __call__(self, texts):
        rows = []
        for text in texts:
            encoding = self.tokenizer.encode(text.strip())
            ids = np.array([encoding.ids], dtype=np.int64)
            mask = np.array([encoding.attention_mask], dtype=np.int64)
            hidden = self.session.run(["last_hidden_state"], {"input_ids": ids, "attention_mask": mask})[0][0]
            pooled = hidden[mask[0] == 1].mean(axis=0)
            vector = self.dense @ pooled
            rows.append(vector / np.linalg.norm(vector))
        return np.stack(rows).astype(np.float32)


def queries():
    return [json.loads(line) for line in (DATA / "queries.jsonl").read_text("utf8").splitlines()]


def qrels():
    grades = {}
    for row in csv.DictReader((DATA / "qrels.tsv").open(encoding="utf8"), delimiter="\t"):
        grades.setdefault(row["query_id"], {})[row["image_id"]] = int(row["grade"])
    return grades


def metrics(order, grades):
    relevant = sum(g == 2 for g in grades.values())
    result = {}
    for k in (5, 10):
        found = sum(grades[i] == 2 for i in order[:k])
        result[f"recall@{k}"] = found / relevant if relevant else None
        result[f"hit@{k}"] = int(found > 0)
    result["precision@5"] = sum(grades[i] == 2 for i in order[:5]) / 5

    def dcg(values):
        return sum((2 ** g - 1) / math.log2(rank + 2) for rank, g in enumerate(values))
    ideal = dcg(sorted(grades.values(), reverse=True)[:10])
    result["ndcg@10"] = dcg([grades[i] for i in order[:10]]) / ideal if ideal else None
    return result


def aggregate(score_matrix, split="test"):
    ids = image_ids()
    grades = qrels()
    rows = []
    for index, query in enumerate(queries()):
        if query["split"] != split or query["kind"] != "positive":
            continue
        order = [ids[i] for i in sorted(range(len(ids)), key=lambda i: (-score_matrix[index, i], ids[i]))]
        rows.append(metrics(order, grades[query["query_id"]]))
    return {k: round(sum(r[k] for r in rows) / len(rows), 4) for k in rows[0]}


def query_vectors():
    output = WORK / "queries.npy"
    if output.exists():
        return np.load(output)
    vectors = TextEncoder()([q["text"] for q in queries()])
    WORK.mkdir(parents=True, exist_ok=True)
    np.save(output, vectors)
    return vectors


def score():
    texts = query_vectors()
    reference = encode_images("fp32", VISUAL_FP32, "full")
    report = {}
    for name, path in visual_variants().items():
        if not path.exists():
            continue
        for decoder in ("full",) if name != "fp32" else ("full", "large_full", "sampled"):
            vectors = encode_images(name, path, decoder)
            cosine = np.sum(vectors * reference, axis=1)
            report[f"{name}/{decoder}"] = dict(
                size_mb=round(path.stat().st_size / 1e6, 1),
                cosine_to_fp32_min=round(float(cosine.min()), 5),
                cosine_to_fp32_mean=round(float(cosine.mean()), 5),
                test=aggregate(texts @ vectors.T), dev=aggregate(texts @ vectors.T, "dev"))
    large = encode_images("fp32", VISUAL_FP32, "large_full")
    sampled = encode_images("fp32", VISUAL_FP32, "sampled")
    report["sampled_vs_large_full_cosine_min"] = round(float(np.sum(large * sampled, axis=1).min()), 5)
    print(json.dumps(report, indent=2))
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("steps", nargs="+", choices=["quantize", "score"])
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if "quantize" in args.steps:
        quantize()
    if "score" in args.steps:
        report = score()
        if args.output:
            args.output.write_text(json.dumps(report, indent=2) + "\n", "utf8")


if __name__ == "__main__":
    main()
