"""Jarvis 知识库开放接口客户端，Python 3.10+，仅使用标准库。"""

from __future__ import annotations

import json
import mimetypes
import os
import re
import secrets
from pathlib import Path
from typing import Any
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


class JarvisError(RuntimeError):
    """HTTP 或业务失败，保留状态与业务码。"""

    def __init__(self, status: int, code: int | None, message: str):
        super().__init__(message)
        self.status, self.code = status, code


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args: Any) -> None:
        return None


class Jarvis:
    def __init__(self, base_url: str, app_id: str, app_key: str, timeout: float = 60):
        url = urlsplit(base_url)
        if (not url.hostname or url.username or url.password or url.query or url.fragment or
                not (url.scheme == "https" or url.scheme == "http" and url.hostname in ("127.0.0.1", "localhost", "::1"))):
            raise ValueError("请提供 HTTPS 服务地址，本机调试可用 HTTP")
        if not app_id or not app_key or any(ch in app_id + app_key for ch in "\r\n"):
            raise ValueError("缺少或无效的应用凭据")
        self._url = base_url.rstrip("/") + "/api/open/v1/knowledge-bases"
        self._headers = {"X-App-Id": app_id, "X-App-Key": app_key, "Accept": "application/json"}
        self._timeout = timeout
        self._client = build_opener(_NoRedirect())

    @classmethod
    def from_env(cls) -> Jarvis:
        return cls(os.environ["JARVIS_BASE_URL"], os.environ["JARVIS_APP_ID"], os.environ["JARVIS_APP_KEY"])

    def _request(self, method: str, suffix: str = "", *, query=None, payload=None, data=None, headers=None) -> Any:
        url = self._url + suffix + ("?" + urlencode(query) if query else "")
        request_headers = self._headers | (headers or {})
        if payload is not None:
            request_headers["Content-Type"] = "application/json"
            data = json.dumps(payload, ensure_ascii=False).encode()
        req = Request(url, data=data, headers=request_headers, method=method)
        try:
            response = self._client.open(req, timeout=self._timeout)
        except HTTPError as exc:
            response = exc
        with response:
            try:
                result = json.load(response)
            except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                raise JarvisError(response.status, None, "响应不是有效 JSON") from exc
            if not isinstance(result, dict):
                raise JarvisError(response.status, None, "响应格式不正确")
            if not 200 <= response.status < 300 or result.get("code") != 200:
                raise JarvisError(response.status, result.get("code"), result.get("message") or "请求失败")
            return result["data"]

    def list_knowledge_bases(self, page: int = 1, size: int = 20) -> dict:
        return self._request("GET", query={"page": page, "size": size})

    def create_knowledge_base(self, name: str, **settings) -> dict:
        return self._request("POST", payload={**settings, "name": name})

    def get_knowledge_base(self, library: str) -> dict:
        return self._request("GET", "/detail", query={"knowledgeBaseId": library})

    def update_knowledge_base(self, library: str, **settings) -> dict:
        return self._request("PUT", payload={**settings, "knowledgeBaseId": library})

    def delete_knowledge_base(self, library: str) -> None:
        self._request("DELETE", query={"knowledgeBaseId": library})

    def list_documents(self, library: str, page: int = 1, size: int = 20) -> dict:
        return self._request("GET", "/documents", query={"knowledgeBaseId": library, "page": page, "size": size})

    def get_document(self, library: str, document: str) -> dict:
        return self._request("GET", "/documents/detail", query={"knowledgeBaseId": library, "documentId": document})

    def reindex(self, library: str, document: str) -> dict:
        return self._request("POST", "/documents/reindex", payload={"knowledgeBaseId": library, "documentId": document})

    def delete_document(self, library: str, document: str) -> None:
        self._request("DELETE", "/documents", query={"knowledgeBaseId": library, "documentId": document})

    def list_chunks(self, library: str, document: str, page: int = 1, size: int = 20) -> dict:
        return self._request("GET", "/documents/chunks", query={
            "knowledgeBaseId": library, "documentId": document, "page": page, "size": size})

    def get_chunk_context(self, library: str, document: str, chunk: str, window: int = 2) -> dict:
        return self._request("GET", "/documents/chunks/context", query={
            "knowledgeBaseId": library, "documentId": document, "chunkId": chunk, "window": window})

    def search(self, libraries: list[str], question: str, **options) -> dict:
        return self._request("POST", "/search", payload={
            **options, "knowledgeBaseIds": libraries, "question": question})

    def batch(self, queries: list[dict]) -> list[dict]:
        return self._request("POST", "/search/batch", payload={"queries": queries})

    def query_table(self, library: str, document: str, **options) -> dict:
        return self._request("POST", "/tables/query", payload={
            **options, "knowledgeBaseId": library, "documentId": document})

    def upload(self, library: str, file: str | Path, idempotency_key: str | None = None, *,
               chunk_size: int | None = None, chunk_overlap: int | None = None) -> dict:
        return self._upload(library, [file], idempotency_key, chunk_size, chunk_overlap, False)

    def import_documents(self, library: str, files: list[str | Path], *,
                         chunk_size: int | None = None, chunk_overlap: int | None = None) -> dict:
        return self._upload(library, files, None, chunk_size, chunk_overlap, True)

    def import_progress(self, library: str, import_id: str) -> dict:
        return self._request("GET", "/documents/imports", query={"knowledgeBaseId": library, "importId": import_id})

    def changes(self, library: str, cursor: int | None = None, size: int = 20) -> dict:
        params = {"knowledgeBaseId": library, "size": size}
        if cursor is not None:
            params["cursor"] = cursor
        return self._request("GET", "/changes", query=params)

    def health(self, library: str, probe: bool = False) -> dict:
        return self._request("GET", "/health", query={"knowledgeBaseId": library, "probe": str(probe).lower()})

    def _upload(self, library, files, idempotency_key, chunk_size, chunk_overlap, batch):
        if not 1 <= len(files) <= 20:
            raise ValueError("请提供 1 至 20 个文件")
        boundary = "Jarvis-" + secrets.token_hex(16)
        headers = {"Content-Type": "multipart/form-data; boundary=" + boundary}
        if idempotency_key is not None:
            if not re.fullmatch(r"[A-Za-z0-9_.:-]{1,128}", idempotency_key):
                raise ValueError("上传幂等键格式无效")
            headers["Idempotency-Key"] = idempotency_key
        fields = {"knowledgeBaseId": library, "chunkSizeCharacters": chunk_size, "chunkOverlapCharacters": chunk_overlap}
        payload = bytearray("".join(
            f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'
            for name, value in fields.items() if value is not None
        ).encode())
        field = "files" if batch else "file"
        for source in files:
            path = Path(source)
            if re.search(r'[\r\n"\\]', path.name):
                raise ValueError("文件名包含不支持的字符")
            mime = mimetypes.guess_type(path.name)[0] or "application/octet-stream"
            payload.extend(f'--{boundary}\r\nContent-Disposition: form-data; name="{field}"; filename="{path.name}"\r\n'.encode())
            payload.extend(f'Content-Type: {mime}\r\n\r\n'.encode())
            payload.extend(path.read_bytes())
            payload.extend(b'\r\n')
        payload.extend(f"--{boundary}--\r\n".encode())
        return self._request("POST", "/documents/imports" if batch else "/documents", data=payload, headers=headers)
