"""Start the service: ``python -m serve``. Settings: see settings.py and .env.example."""

from __future__ import annotations

import argparse
import ipaddress
import logging
import sys


def main() -> int:
    parser = argparse.ArgumentParser(description="Dịch vụ ML nội bộ của ResuMate")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8000)
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    from settings import Settings

    settings = Settings.from_env()
    if not settings.token and not _loopback(args.host):
        print("Từ chối khởi động: mở ra ngoài máy này thì phải đặt INTERNAL_ML_TOKEN (dịch vụ xử lý CV của người dùng).", file=sys.stderr)
        return 2

    import uvicorn

    from serve.app import create_app

    # One process: the models live in its memory, and the GPU could not serve two copies anyway.
    uvicorn.run(create_app(settings), host=args.host, port=args.port, access_log=False, log_level="warning")
    return 0


def _loopback(host: str) -> bool:
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return host == "localhost"


if __name__ == "__main__":
    raise SystemExit(main())
