#!/bin/bash
# Runs on the Colab VM, started in the background by imggen.py.
# Installs the Python packages once, fetches cloudflared, then starts server.py.
B="${IMGGEN_HOME:-/content/imggen}"
cd "$B" || exit 1

if [ ! -f .installed ]; then
  echo installing > phase
  if ! pip install -q -U diffusers transformers accelerate peft safetensors ftfy imageio imageio-ffmpeg \
        "gradio>=4.44" fastapi uvicorn requests huggingface_hub > install.log 2>&1; then
    echo install_failed > phase
    exit 1
  fi
  if [ ! -x cloudflared ]; then
    curl -fsSL -o cloudflared \
      https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64 \
      && chmod +x cloudflared
  fi
  touch .installed
fi

echo running > phase
python3 server.py >> server.log 2>&1
echo stopped > phase
