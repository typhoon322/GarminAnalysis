"""Garmin personal-data MCP server — SQLite only, never calls Garmin.

Transports:
  - stdio (default): Claude Desktop / Cursor
  - optional Streamable HTTP: ``python -m app.mcp_server --http --port 8766``
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

from app.archive import Archive, open_default_archive
from app.mcp_tools import TOOL_DEFINITIONS, McpToolService, json_tool_result

SERVER_NAME = "garmin-personal-data"
SERVER_VERSION = "1.0.0"
PROTOCOL_VERSION = "2024-11-05"


def _archive_from_args(db: Path | None) -> Archive:
    if db is not None:
        return Archive(db)
    return open_default_archive()


class McpSession:
    def __init__(self, archive: Archive):
        self.archive = archive
        self.tools = McpToolService(archive)

    def handle(self, message: dict[str, Any]) -> dict[str, Any] | None:
        """Handle one JSON-RPC message; notifications return None."""
        if "method" not in message:
            return _error(message.get("id"), -32600, "Invalid Request")
        method = message["method"]
        msg_id = message.get("id")
        params = message.get("params") or {}

        # Notifications (no id) — acknowledge silently.
        if msg_id is None and method in {"notifications/initialized", "initialized"}:
            return None

        if method == "initialize":
            return _result(
                msg_id,
                {
                    "protocolVersion": PROTOCOL_VERSION,
                    "capabilities": {"tools": {"listChanged": False}},
                    "serverInfo": {"name": SERVER_NAME, "version": SERVER_VERSION},
                },
            )
        if method == "ping":
            return _result(msg_id, {})
        if method == "tools/list":
            return _result(msg_id, {"tools": TOOL_DEFINITIONS})
        if method == "tools/call":
            name = params.get("name")
            arguments = params.get("arguments") or {}
            try:
                payload = self.tools.dispatch(str(name), arguments if isinstance(arguments, dict) else {})
                text = json_tool_result(payload)
                return _result(
                    msg_id,
                    {
                        "content": [{"type": "text", "text": text}],
                        "structuredContent": payload,
                        "isError": False,
                    },
                )
            except Exception as exc:  # noqa: BLE001 — surface to MCP client
                err = {"ok": False, "error": str(exc), "source": "sqlite"}
                return _result(
                    msg_id,
                    {
                        "content": [{"type": "text", "text": json_tool_result(err)}],
                        "isError": True,
                    },
                )
        return _error(msg_id, -32601, f"Method not found: {method}")


def _result(msg_id: Any, result: Any) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": msg_id, "result": result}


def _error(msg_id: Any, code: int, message: str) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": msg_id, "error": {"code": code, "message": message}}


def run_stdio(archive: Archive) -> int:
    """Newline-delimited JSON-RPC over stdin/stdout (Cursor / Claude Desktop)."""
    session = McpSession(archive)
    stdin = sys.stdin
    # Binary-safe line reader for UTF-8 JSON.
    while True:
        line = stdin.readline()
        if line == "":
            break
        line = line.strip()
        if not line:
            continue
        try:
            message = json.loads(line)
        except json.JSONDecodeError:
            sys.stdout.write(json.dumps(_error(None, -32700, "Parse error"), ensure_ascii=False) + "\n")
            sys.stdout.flush()
            continue
        response = session.handle(message if isinstance(message, dict) else {})
        if response is not None:
            sys.stdout.write(json.dumps(response, ensure_ascii=False, default=str) + "\n")
            sys.stdout.flush()
    return 0


def run_http(archive: Archive, *, host: str = "127.0.0.1", port: int = 8766) -> int:
    """Minimal Streamable-HTTP style JSON-RPC endpoint (localhost only)."""
    from fastapi import FastAPI, Request
    from fastapi.responses import JSONResponse
    import uvicorn

    session = McpSession(archive)
    api = FastAPI(title=SERVER_NAME, docs_url=None, redoc_url=None)

    @api.get("/health")
    def health():
        return {"ok": True, "server": SERVER_NAME, "source": "sqlite"}

    @api.get("/mcp/tools")
    def list_tools():
        return {"tools": TOOL_DEFINITIONS}

    @api.post("/mcp")
    async def mcp_endpoint(request: Request):
        body = await request.json()
        if isinstance(body, list):
            out = []
            for item in body:
                if isinstance(item, dict):
                    resp = session.handle(item)
                    if resp is not None:
                        out.append(resp)
            return JSONResponse(out)
        if not isinstance(body, dict):
            return JSONResponse(_error(None, -32600, "Invalid Request"), status_code=400)
        resp = session.handle(body)
        if resp is None:
            return JSONResponse({"ok": True})
        return JSONResponse(resp)

    @api.post("/mcp/tools/{name}")
    async def call_tool(name: str, request: Request):
        try:
            arguments = await request.json()
        except Exception:
            arguments = {}
        if not isinstance(arguments, dict):
            arguments = {}
        payload = session.tools.dispatch(name, arguments)
        return JSONResponse(payload)

    uvicorn.run(api, host=host, port=port, log_level="info")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Garmin personal-data MCP (SQLite read-only).")
    parser.add_argument("--db", type=Path, default=None, help="SQLite archive path")
    parser.add_argument("--http", action="store_true", help="Serve optional HTTP transport on localhost")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8766)
    args = parser.parse_args(argv)
    archive = _archive_from_args(args.db)
    try:
        if args.http:
            return run_http(archive, host=args.host, port=args.port)
        return run_stdio(archive)
    finally:
        archive.close()


if __name__ == "__main__":
    raise SystemExit(main())
