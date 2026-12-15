"""
Vajra model server on Modal.

Serves an open-weight model through vLLM with an OpenAI-compatible API.
The GPU scales to zero when idle, so you only use credits while commands run.

Deploy:
    pip install modal
    modal setup                      # one-time login
    modal secret create vajra-api VAJRA_API_KEY=<pick-a-long-random-string>
    modal deploy server/modal_app.py

Modal prints a URL ending in .modal.run. Put it, plus "/v1", in the client's
config.toml as base_url, and the same API key as api_key.
"""

import subprocess

import modal

# Swap the model here. Qwen3-8B fits on one L4 (24 GB) in fp16.
MODEL = "Qwen/Qwen3-8B"
GPU = "L4"
PORT = 8000

image = (
    modal.Image.debian_slim(python_version="3.11")
    .pip_install("vllm==0.8.5", "huggingface_hub[hf_transfer]")
    .env({"HF_HUB_ENABLE_HF_TRANSFER": "1"})
)

# Model weights are cached in a volume so cold starts don't re-download them.
weights = modal.Volume.from_name("vajra-weights", create_if_missing=True)

app = modal.App("vajra-model")


@app.function(
    image=image,
    gpu=GPU,
    volumes={"/root/.cache/huggingface": weights},
    secrets=[modal.Secret.from_name("vajra-api")],
    scaledown_window=300,  # shut the GPU down after 5 idle minutes
    timeout=60 * 60,
)
@modal.concurrent(max_inputs=8)
@modal.web_server(port=PORT, startup_timeout=15 * 60)
def serve():
    import os

    cmd = [
        "vllm", "serve", MODEL,
        "--host", "0.0.0.0",
        "--port", str(PORT),
        "--api-key", os.environ["VAJRA_API_KEY"],
        "--max-model-len", "16384",
        "--dtype", "half",
        "--gpu-memory-utilization", "0.92",
    ]
    subprocess.Popen(cmd)
