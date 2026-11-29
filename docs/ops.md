# 运维说明

面向本机部署：密钥轮换、HARD HALT 恢复、SQLite 备份、schema 变更适配。

## 轮换 Personal API Key

1. 在 Garmin Connect → Personal API Key 页面创建新 Key（旧 Key 可撤销）。
2. 在本机分析页「设置」里粘贴新 Key 并保存，或编辑 `data/secrets.json` 对应配置的 `personal_api_key`。
3. 删除过期令牌缓存：`data/tokens/<配置>/bearer.json`（下次同步会用新 Key 换令牌）。
4. **不要**把 Key 写进仓库、截图或 MCP 配置明文日志。

## 从 HARD HALT 恢复

触发条件：10 分钟内第二次 HTTP 429 → 写入 `hard_halt_until = now + 72h`（见 `docs/garmin-personal-data-guide.md` Constraint B / N3）。

状态位置：`data/archive.sqlite3` 表 `kv`，键 `rate.hard_halt_until`；`sync_log` 也会留下 `hard_halt` 记录。

**人工确认佳明侧已解除限制后**，用只读之外的运维命令清除：

```bash
cd /path/to/GarminAnalysis
.venv/bin/python - <<'PY'
from app.archive import open_default_archive
from app.rate_gate import RateGate
arch = open_default_archive()
RateGate(arch).clear_hard_halt()
print("hard_halt cleared", arch.get_hard_halt_until())
arch.close()
PY
```

清除前请等待官方冷却结束；过早重试可能再次锁定。仪表盘/MCP **不会**自动清除 HARD HALT。

## 备份 SQLite 归档

权威数据在 `data/archive.sqlite3`（WAL 模式，可能另有 `-wal` / `-shm`）。

推荐在同步空闲时：

```bash
sqlite3 data/archive.sqlite3 "PRAGMA wal_checkpoint(TRUNCATE);"
cp -a data/archive.sqlite3 "backups/archive-$(date +%Y%m%d).sqlite3"
```

同时备份 `data/secrets.json`（私密）到加密位置。JSON 缓存 `data/cache/*/bundle.json` 可重建，不是权威源。

## Garmin API schema 变更时

1. 用夹具更新 `tests/fixtures/*.json`，跑 `pytest`。
2. 适配解析逻辑主要在 `app/normalize.py` 与 `app/garmin_sync.py`。
3. GDPR 导入路径在 `app/gdpr_import.py`；字段缺失应保持 NULL，不要臆造。
4. MCP / 仪表盘只读 SQLite，schema 稳定后一般无需改 AI 工具层。

## 相关命令速查

| 用途 | 命令 |
| --- | --- |
| GDPR 冷启动 | `python -m app.gdpr_import <zip>` |
| API 同步 | `python -m app.sync_cli --api-sync` |
| MCP | `python -m app.mcp_server` |
| 仪表盘 | `uvicorn app.main:app --host 127.0.0.1 --port 8765` → `/dashboard` |
| 晨报 | `python -m app.briefing --print` |
| 阈值警报 | `python -m app.alerts --rules examples/alerts/rules.yaml` |
| 跨源相关 | `python -m app.cross_cli correlate --start … --end …` |
