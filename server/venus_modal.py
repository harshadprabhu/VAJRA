"""
Vajra's screen model on Modal: UI-Venus-2-9B (inclusionAI), a model trained to operate phones.

It runs behind vLLM's OpenAI-compatible API on one L4 GPU, in FP8 so the 9B model fits with room for
screenshots. The GPU sleeps after 5 idle minutes (no cost while asleep); Vajra wakes it when you start
speaking, so it is usually ready by the time you finish.

Deploy (or let .github/workflows/venus.yml do it with the MODAL_TOKEN_ID / MODAL_TOKEN_SECRET secrets):
    pip install modal
    modal setup
    modal secret create vajra-api VAJRA_API_KEY=<a-long-random-string>
    modal deploy server/venus_modal.py

Modal prints a URL ending in .modal.run. In Vajra: AI -> "Your own UI-Venus server", paste the URL + "/v1"
and the same key.

Privacy: screenshots go only to this server (yours), and vLLM keeps no logs of requests by default.
License: the UI-Venus-2 weights' license is marked "pending final confirmation" on Hugging Face; fine to
try, check it before shipping it to others. UI-Venus-1.5 (Apache-2.0) uses a different prompt format.
"""

import os
import subprocess

import modal

MODEL = os.environ.get("VENUS_MODEL", "inclusionAI/UI-Venus-2-9B")
GPU = os.environ.get("VENUS_GPU", "L4")
PORT = 8000

image = (
    modal.Image.debian_slim(python_version="3.11")
    # The model is Qwen3.5-based: it needs a recent vLLM. Pin it once a deploy is verified.
    .pip_install("vllm", "huggingface_hub[hf_transfer]")
    .env({"HF_HUB_ENABLE_HF_TRANSFER": "1"})
)

# Weights stay in a volume, so waking up doesn't download 18 GB again.
weights = modal.Volume.from_name("vajra-weights", create_if_missing=True)

app = modal.App("vajra-venus")


@app.function(
    image=image,
    gpu=GPU,
    volumes={"/root/.cache/huggingface": weights},
    secrets=[modal.Secret.from_name("vajra-api")],
    scaledown_window=300,  # sleep after 5 idle minutes
    timeout=60 * 60,
)
@modal.concurrent(max_inputs=4)
@modal.web_server(port=PORT, startup_timeout=20 * 60)
def serve():
    cmd = [
        "vllm", "serve", MODEL,
        "--served-model-name", "ui-venus",
        "--host", "0.0.0.0",
        "--port", str(PORT),
        "--api-key", os.environ["VAJRA_API_KEY"],
        "--max-model-len", "32768",
        # FP8 halves the memory on an L4 (Ada GPUs run it natively) with little loss.
        "--quantization", "fp8",
        "--gpu-memory-utilization", "0.92",
        "--reasoning-parser", "qwen3",
        "--limit-mm-per-prompt", '{"image": 3}',
    ]
    subprocess.Popen(cmd)
