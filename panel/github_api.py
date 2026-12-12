"""Panelin GitHub deposuyla konuşan kısmı (dosya okuma/yazma, çalıştırma başlatma)."""
from __future__ import annotations

import base64

import requests

WORKFLOW_FILE = "fiyat-takip.yml"


class GitHubError(Exception):
    pass


class GitHub:
    def __init__(self, owner: str, repo: str, token: str):
        self.owner, self.repo, self.token = owner.strip(), repo.strip(), token.strip()
        self.base = f"https://api.github.com/repos/{self.owner}/{self.repo}"
        self._branch = None

    def _headers(self, accept="application/vnd.github+json"):
        h = {"Accept": accept, "X-GitHub-Api-Version": "2022-11-28"}
        if self.token:
            h["Authorization"] = f"Bearer {self.token}"
        return h

    def _check(self, r, what):
        if r.status_code >= 400:
            msg = ""
            try:
                msg = r.json().get("message", "")
            except Exception:
                msg = r.text[:200]
            hints = {
                401: "Erişim anahtarı (token) geçersiz ya da süresi dolmuş.",
                403: "Anahtarın bu işlem için izni yok (Contents ve Actions: Read and write gerekli).",
                404: "Depo ya da dosya bulunamadı. Kullanıcı adı ve depo adını kontrol et.",
            }
            raise GitHubError(f"{what}: {hints.get(r.status_code, '')} (HTTP {r.status_code} {msg})".strip())
        return r

    @property
    def branch(self) -> str:
        if not self._branch:
            r = self._check(requests.get(self.base, headers=self._headers(), timeout=20), "Depo bilgisi")
            self._branch = r.json().get("default_branch", "main")
        return self._branch

    def read(self, path: str) -> str | None:
        """Dosyanın güncel içeriği (yoksa None)."""
        r = requests.get(f"{self.base}/contents/{path}", params={"ref": self.branch},
                         headers=self._headers("application/vnd.github.raw"), timeout=30)
        if r.status_code == 404:
            return None
        self._check(r, f"{path} okunamadı")
        r.encoding = "utf-8"
        return r.text

    def sha_of(self, path: str) -> str | None:
        r = requests.get(f"{self.base}/contents/{path}", params={"ref": self.branch},
                         headers=self._headers(), timeout=20)
        if r.status_code == 404:
            return None
        return self._check(r, f"{path} bilgisi").json().get("sha")

    def write(self, path: str, text: str, message: str) -> None:
        body = {
            "message": message,
            "content": base64.b64encode(text.encode("utf-8")).decode(),
            "branch": self.branch,
        }
        sha = self.sha_of(path)
        if sha:
            body["sha"] = sha
        r = requests.put(f"{self.base}/contents/{path}", json=body, headers=self._headers(), timeout=30)
        self._check(r, f"{path} kaydedilemedi")

    def dispatch(self, komut: str = "check") -> None:
        r = requests.post(f"{self.base}/actions/workflows/{WORKFLOW_FILE}/dispatches",
                          json={"ref": self.branch, "inputs": {"komut": komut}},
                          headers=self._headers(), timeout=20)
        self._check(r, "Çalıştırma başlatılamadı")

    def latest_run(self) -> dict | None:
        r = requests.get(f"{self.base}/actions/workflows/{WORKFLOW_FILE}/runs",
                         params={"per_page": 1}, headers=self._headers(), timeout=20)
        if r.status_code == 404:
            return None
        runs = self._check(r, "Çalıştırma bilgisi").json().get("workflow_runs", [])
        return runs[0] if runs else None
