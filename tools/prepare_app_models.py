"""Prepare the model package that Gradle bundles into the APK (model-assets/models, not tracked by Git).

Inputs are the pinned artifacts produced by the A05/A06 tools:
  tmp/a05/clip_vit_b32_visual_fp32.onnx      visual branch + projection, FP32 export
  tmp/a06/source/onnx/model_quint8_avx2.onnx text body, published U8U8 INT8 graph
  tmp/a06/clip_multilingual_dense.f32        768 -> 512 Dense projection
  tmp/a06/source/vocab.txt                   cased WordPiece vocabulary

The visual graph is stored with FP16 initializers followed by Cast nodes. ONNX Runtime folds the casts at
session load, so inference stays FP32 while the file is half the size (351.6 MB -> 176.1 MB). On the A14 set
every image vector matches the FP32 export with cosine 1.0 (tools/model_variants.py, "fp16_weights").
"""
import hashlib
import json
import shutil
from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "model-assets/models"
SOURCES = {
    "text.onnx": ROOT / "tmp/a06/source/onnx/model_quint8_avx2.onnx",
    "dense.f32": ROOT / "tmp/a06/clip_multilingual_dense.f32",
    "vocab.txt": ROOT / "tmp/a06/source/vocab.txt",
}
VISUAL_FP32 = ROOT / "tmp/a05/clip_vit_b32_visual_fp32.onnx"
EXPECTED = {
    "visual.onnx": "b264d691b73f80de44544cb71f8cc7513e806bc7c828344b71298473c951bba2",
    "text.onnx": "fbc8fbeaa5237d96bd1bf430057c70d34de8334a463e933a5faa305f6caeed9c",
    "dense.f32": "e5f6548cbcef6c62631b3946d89042ab4c8451762c7bb0a3be11eb6c480b686d",
    "vocab.txt": "fe0fda7c425b48c516fc8f160d594c8022a0808447475c1a7c6d6479763f310c",
}
FP32_SHA256 = "4bd22c1cab0e6b2a725a3d9e729c3a3c0338f5a2ecf34349cbed4c6aeaeb17bd"


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(1 << 20):
            digest.update(chunk)
    return digest.hexdigest()


def fp16_weights(source, target):
    model = onnx.load(source)
    graph = model.graph
    replaced, casts = [], []
    for initializer in list(graph.initializer):
        array = numpy_helper.to_array(initializer)
        if array.dtype == np.float32 and array.size >= 1024:
            half = numpy_helper.from_array(array.astype(np.float16), initializer.name + "_fp16")
            replaced.append(half)
            casts.append(helper.make_node("Cast", [half.name], [initializer.name], to=TensorProto.FLOAT,
                                          name=initializer.name + "_cast"))
            graph.initializer.remove(initializer)
    graph.initializer.extend(replaced)
    for cast in reversed(casts):
        graph.node.insert(0, cast)
    onnx.checker.check_model(model)
    onnx.save(model, target)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    assert sha256(VISUAL_FP32) == FP32_SHA256, "unexpected FP32 visual export"
    fp16_weights(VISUAL_FP32, OUT / "visual.onnx")
    for name, source in SOURCES.items():
        shutil.copyfile(source, OUT / name)
    manifest = {}
    for name in EXPECTED:
        digest = sha256(OUT / name)
        manifest[name] = dict(sha256=digest, bytes=(OUT / name).stat().st_size)
        status = "ok" if digest == EXPECTED[name] else "CHANGED - update MultilingualClipProfile"
        print(f"{name:12s} {manifest[name]['bytes']:>11,d} {digest} {status}")
    (ROOT / "tmp/model_manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", "utf8")


if __name__ == "__main__":
    main()
