"""Provision the three pinned Turkish query encoder files for a debug installation."""
import argparse
from pathlib import Path
from a11_install_model import install

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--source", type=Path, default=Path(__file__).resolve().parents[1] / "tmp/a06")
    args = parser.parse_args()
    artifacts = [
        ("source/onnx/model_quint8_avx2.onnx", "text.onnx", "fbc8fbeaa5237d96bd1bf430057c70d34de8334a463e933a5faa305f6caeed9c"),
        ("clip_multilingual_dense.f32", "dense.f32", "e5f6548cbcef6c62631b3946d89042ab4c8451762c7bb0a3be11eb6c480b686d"),
        ("source/vocab.txt", "vocab.txt", "fe0fda7c425b48c516fc8f160d594c8022a0808447475c1a7c6d6479763f310c"),
    ]
    for path, name, digest in artifacts:
        install([args.adb, "-s", args.serial], args.source / path, name, digest)
