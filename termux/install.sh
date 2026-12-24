#!/data/data/com.termux/files/usr/bin/bash
set -eu
cd "$(dirname "$0")"
apt update
apt install -y --no-install-recommends python python-pip mediamtx curl
python -m pip install --only-binary=:all: -r requirements.txt
mediamtx --version
python -m uvicorn --version
echo "Ready. On your private hotspot run: bash ~/linkrescue/termux/start.sh"
