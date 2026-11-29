"""SELECT-only SQL whitelist for garmin_query (guide N1 / Module A)."""

from __future__ import annotations

import re

# Forbidden keywords as whole words (case-insensitive).
_FORBIDDEN = re.compile(
    r"\b("
    r"INSERT|UPDATE|DELETE|DROP|ALTER|CREATE|REPLACE|TRUNCATE|ATTACH|DETACH|"
    r"PRAGMA|VACUUM|REINDEX|GRANT|REVOKE|INTO|EXEC|EXECUTE|TRIGGER|"
    r"COPY|LOAD_EXTENSION|INSTALL|UNINSTALL"
    r")\b",
    re.IGNORECASE,
)

# Allow a single SELECT / WITH…SELECT statement; reject multi-statement.
_MULTI_STMT = re.compile(r";\s*\S", re.DOTALL)
_LEADING_SELECT = re.compile(
    r"^\s*(WITH\b[\s\S]+?)?\bSELECT\b",
    re.IGNORECASE,
)


class SqlGuardError(ValueError):
    pass


def assert_readonly_select(sql: str) -> str:
    """Return cleaned SQL or raise SqlGuardError if not a safe read-only SELECT."""
    if not isinstance(sql, str) or not sql.strip():
        raise SqlGuardError("SQL 为空。")
    text = sql.strip()
    # Strip a single trailing semicolon.
    if text.endswith(";"):
        text = text[:-1].rstrip()
    if _MULTI_STMT.search(text + " "):
        raise SqlGuardError("只允许单条 SELECT 语句。")
    if _FORBIDDEN.search(text):
        raise SqlGuardError(
            "拒绝写操作或危险关键字（INSERT/UPDATE/DELETE/DROP/ALTER/CREATE/…）。"
        )
    if not _LEADING_SELECT.search(text):
        raise SqlGuardError("只允许 SELECT（或 WITH … SELECT）查询。")
    # Extra: reject comments that might smuggle keywords after strip — keep simple.
    if "--" in text or "/*" in text:
        # Still allow if forbidden words aren't present; strip line comments for re-check.
        stripped = re.sub(r"--.*?$", "", text, flags=re.MULTILINE)
        stripped = re.sub(r"/\*.*?\*/", "", stripped, flags=re.DOTALL)
        if _FORBIDDEN.search(stripped) or not _LEADING_SELECT.search(stripped):
            raise SqlGuardError("注释后的 SQL 仍必须是只读 SELECT。")
        text = stripped.strip()
    return text
