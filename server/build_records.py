#!/usr/bin/env python3
"""Private TSL Hub construction archive. No game or warehouse mutations."""
import argparse
import collections
from contextlib import contextmanager
import datetime as dt
import hashlib
import json
import math
import os
from pathlib import Path
import re
import sqlite3
import shutil
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from zoneinfo import ZoneInfo

SCHEMA = 1
ZONE = ZoneInfo("Asia/Shanghai")
AUTH_URL = "http://tslmc.cc.cd:25555/api/me"
BINDING_URL = "http://127.0.0.1:6332/construction/preferences"
TEXT_FIELDS = {"phase": 80, "step": 120, "item": 160, "clientVersion": 64, "minecraft": 32,
               "code": 80, "protocol": 80, "outcome": 80}
NUMBER_FIELDS = {"count", "placed", "amount", "itemTypes", "elapsedMs", "receiptToPickupMs", "retry",
                 "layer", "remaining", "activeMillis", "unobservedMillis", "requestedItems", "expectedTypes"}
NUMBER_FIELDS |= {"requestedAt", "firstItemAt", "allItemsAt", "botReceiptAt", "received"}
ID = re.compile(r"[a-f0-9-]{36}\Z")


class SyncConflict(ValueError):
    pass


def shared_owner(user):
    qq = user.get("qq", "")
    if not isinstance(qq, str) or not re.fullmatch(r"[1-9][0-9]{4,11}", qq):
        raise PermissionError("请先在设置中完成 QQ 绑定，建筑仍保留在本地")
    return hashlib.sha256(("tsl-shared-buildings-v1/" + qq).encode()).hexdigest()


def shared_payload(body):
    if not isinstance(body, dict):
        raise ValueError("建筑同步内容必须是对象")
    if type(body.get("schema")) is not int or body["schema"] != 1 or type(body.get("revision")) is not int or not 0 <= body["revision"] <= 9_007_199_254_740_991:
        raise ValueError("建筑同步版本或修订号无效")
    if type(body.get("active")) is not bool or "deleted" in body and type(body["deleted"]) is not bool:
        raise ValueError("建筑施工或删除状态无效")
    value = body.get("project", {})
    if not isinstance(value, dict):
        raise ValueError("建筑元数据必须是对象")
    result = {key: label(value.get(key), limit) for key, limit in
              (("id", 36), ("name", 48), ("serverScope", 24), ("dimension", 160), ("sourceHash", 64),
               ("transform", 65_536), ("fileName", 180), ("phase", 20))}
    if not ID.fullmatch(result["id"]) or str(uuid.UUID(result["id"])) != result["id"]:
        raise ValueError("建筑编号无效")
    if not re.fullmatch(r"[a-f0-9]{24}", result["serverScope"]) or not re.fullmatch(r"[a-f0-9]{64}", result["sourceHash"]):
        raise ValueError("建筑来源标识无效")
    if not re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", result["dimension"]) or not result["transform"].startswith("|"):
        raise ValueError("建筑维度或变换无效")
    filename = result["fileName"]
    if "/" in filename or "\\" in filename or filename in (".", "..") or not filename.lower().endswith(".litematic"):
        raise ValueError("仅同步投影文件名，不接受文件路径或文件内容")
    if result["phase"] not in ("ready", "paused", "complete", "shelved", "building"):
        raise ValueError("建筑状态无效")
    result["createdAt"] = instant(value.get("createdAt")).isoformat()

    def placement(raw, relative=False):
        if not isinstance(raw, dict):
            raise ValueError("投影变换无效")
        key = "pos" if relative else "origin"
        position = raw.get(key)
        if not isinstance(position, list) or len(position) != 3 or any(type(n) is not int for n in position):
            raise ValueError("投影坐标无效")
        if abs(position[0]) > 30_000_000 or abs(position[2]) > 30_000_000 or abs(position[1]) > 8192:
            raise ValueError("投影坐标超出范围")
        rotation, mirror = raw.get("rotation"), raw.get("mirror")
        if rotation not in ("NONE", "CLOCKWISE_90", "CLOCKWISE_180", "COUNTERCLOCKWISE_90") or mirror not in ("NONE", "LEFT_RIGHT", "FRONT_BACK"):
            raise ValueError("投影旋转或镜像无效")
        output = {key: position, "rotation": rotation, "mirror": mirror}
        for name in ("name", "ignore_entities", "enabled", "enable_render", "rendering_enabled", "render_enclosing_box", "locked", "locked_coords", "bb_color", "verifier_type"):
            if name in raw:
                entry = raw[name]
                if name in ("name", "verifier_type"):
                    entry = label(entry, 180)
                elif name in ("locked_coords", "bb_color"):
                    if type(entry) is not int or not 0 <= entry <= 0xFFFFFF:
                        raise ValueError("投影显示配置无效")
                elif type(entry) is not bool:
                    raise ValueError("投影开关配置无效")
                output[name] = entry
        return output

    raw = value.get("placement", {})
    result["placement"] = placement(raw)
    regions = raw.get("placements", [])
    if not isinstance(regions, list) or len(regions) > 4096 or any(not isinstance(row, dict) for row in regions):
        raise ValueError("投影子区域数量无效")
    result["placement"]["placements"] = [{"name": label(row.get("name"), 180), "placement": placement(row.get("placement"), True)} for row in regions]
    kind = raw.get("buildingType", "BUILDING")
    if kind not in ("BUILDING", "MAP_ART"):
        raise ValueError("建筑类型无效")
    result["placement"]["buildingType"] = kind
    if kind == "MAP_ART":
        result["placement"]["localMapFile"] = True
    if "materialRules" in raw:
        rules = raw["materialRules"]
        if kind != "BUILDING" or not isinstance(rules, dict) or len(rules) > 1024:
            raise ValueError("建筑材料调整无效")
        for source, target in rules.items():
            if any(not isinstance(item, str) or not re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", item)
                   or len(item) > 160 for item in (source, target)) or source == "minecraft:air" or target in rules:
                raise ValueError("建筑材料替换无效")
        if rules:
            result["placement"]["materialRules"] = rules
    cache = value.get("cache", {})
    if not isinstance(cache, dict):
        raise ValueError("建筑缓存无效")
    clean = {}
    for name in ("totalTargets", "remaining", "confirmed", "unknown", "unknownCost", "unsupportedSource", "layer"):
        entry = cache.get(name, 0)
        if type(entry) is not int or not (-8192 if name == "layer" else 0) <= entry <= (8192 if name == "layer" else 9_007_199_254_740_991):
            raise ValueError("建筑进度数据无效")
        clean[name] = entry
    clean["scanComplete"] = cache.get("scanComplete") is True
    for name in ("scanAt", "progressAt"):
        if cache.get(name):
            clean[name] = instant(cache[name]).isoformat()
    materials = cache.get("materials", {})
    if not isinstance(materials, dict) or len(materials) > 16_384:
        raise ValueError("建筑材料缓存无效")
    if any(not re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", key) or len(key) > 160 or type(amount) is not int or not 0 < amount <= 1_000_000_000 for key, amount in materials.items()):
        raise ValueError("材料标识或数量无效")
    clean["materials"] = materials
    items = cache.get("materialItems", list(materials))
    if not isinstance(items, list) or len(items) > 16_384 or any(not isinstance(item, str) or len(item) > 160 or not re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", item) for item in items):
        raise ValueError("工程建材标识无效")
    clean["materialItems"] = list(dict.fromkeys(items))
    result["cache"] = clean
    local = label(body.get("localId"), 36)
    if not ID.fullmatch(local) or str(uuid.UUID(local)) != local:
        raise ValueError("本机建筑编号无效")
    return result, local


def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def instant(text):
    if not isinstance(text, str) or len(text) > 40:
        raise ValueError("时间格式错误")
    value = dt.datetime.fromisoformat(text.replace("Z", "+00:00"))
    if value.tzinfo is None or value.year < 2020 or value > dt.datetime.now(dt.timezone.utc) + dt.timedelta(days=1):
        raise ValueError("时间超出允许范围")
    return value.astimezone(dt.timezone.utc)


def label(value, limit):
    if not isinstance(value, str) or not value.strip() or len(value) > limit or any(ord(c) < 32 for c in value):
        raise ValueError("文本字段无效")
    return value.strip()


def metrics(event):
    kind, data = event["type"], event["detail"]
    result = {"events": 1}
    counters = {"place_intent": "placementAttempts", "place_packet": "placementPackets", "started": "sessions",
                "completed": "completedRuns", "paused": "pauses", "layer_completed": "layersCompleted",
                "withdraw_intent": "supplyRequests", "craft_intent": "craftRequests", "delivery_verified": "deliveries",
                "state_transition": "stateTransitions", "state_transition_rejected": "rejectedTransitions",
                "supply_window_v2": "supplyWindows", "supply_cycle_finished_v1": "supplyCycles",
                "empty_box_planned_v1": "emptyBoxPlans", "empty_box_unavailable_v1": "emptyBoxFallbacks"}
    if kind in counters:
        result[counters[kind]] = 1
    if kind == "blocks_confirmed":
        result.update(confirmedBlocks=data.get("count", 0), placedBlocks=data.get("placed", 0))
    if kind == "withdraw_intent":
        result["requestedItems"] = data.get("requestedItems", 0)
    if kind == "craft_intent":
        result["craftItems"] = data.get("amount", 0)
    if kind == "delivery_verified":
        result["deliveryMillis"] = data.get("elapsedMs", 0)
    if kind == "empty_box_received_v1":
        result["emptyBoxesReceived"] = data.get("amount", 0)
    if kind in {"failure", "cloud_error"} or kind.endswith(("_failed", "_rejected", "_recovery_required")):
        result["errorEvents"] = 1
    return result


def interval_parts(event):
    """Split measured active time at local midnight; never count pause/offline gaps."""
    detail = event["detail"]
    end = instant(event["at"])
    active = detail.get("activeMillis", 0)
    if active > 30_000 or detail.get("unobservedMillis", 0) > 604_800_000:
        raise ValueError("计时间隔过长")
    start = end - dt.timedelta(milliseconds=active)
    phase = detail.get("phase", "")
    category = ("printingMillis" if phase in {"print", "cruise", "confirm"} else
                "movingMillis" if phase in {"fly", "recover_flight", "settle"} else
                "supplyMillis" if phase in {"preflight", "supply", "back", "arm"} else
                "inventoryMillis" if phase in {"packing", "unpack"} else "verificationMillis")
    while start < end:
        tomorrow = start.astimezone(ZONE).date() + dt.timedelta(days=1)
        boundary = dt.datetime.combine(tomorrow, dt.time(), ZONE).astimezone(dt.timezone.utc)
        stop = min(end, boundary)
        elapsed = round((stop - start).total_seconds() * 1000)
        yield start.astimezone(ZONE).date().isoformat(), {"activeMillis": elapsed, category: elapsed}
        start = stop
    if detail.get("unobservedMillis", 0):
        yield end.astimezone(ZONE).date().isoformat(), {"unobservedMillis": detail["unobservedMillis"]}


class Archive:
    def __init__(self, path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self.connect() as db:
            version = db.execute("PRAGMA user_version").fetchone()[0]
            if version not in (0, SCHEMA):
                raise ValueError("不支持的数据库版本，保留原数据库")
            db.executescript("""
              CREATE TABLE IF NOT EXISTS users(id TEXT PRIMARY KEY, name TEXT NOT NULL, updated_at TEXT NOT NULL);
              CREATE TABLE IF NOT EXISTS projects(user_id TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL,
                server_scope TEXT NOT NULL, source_hash TEXT NOT NULL, created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL, archived INTEGER NOT NULL, phase TEXT NOT NULL, PRIMARY KEY(user_id,id));
              CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY, user_id TEXT NOT NULL, project_id TEXT NOT NULL,
                source_id TEXT NOT NULL, sequence INTEGER NOT NULL, at TEXT NOT NULL, day TEXT NOT NULL,
                type TEXT NOT NULL, detail TEXT NOT NULL, digest TEXT NOT NULL,
                UNIQUE(user_id,source_id,sequence));
              CREATE INDEX IF NOT EXISTS events_project_time ON events(user_id,project_id,at);
              CREATE INDEX IF NOT EXISTS events_day ON events(user_id,day);
              CREATE TABLE IF NOT EXISTS daily(user_id TEXT NOT NULL, project_id TEXT NOT NULL, day TEXT NOT NULL,
                metric TEXT NOT NULL, value INTEGER NOT NULL, PRIMARY KEY(user_id,project_id,day,metric));
              CREATE INDEX IF NOT EXISTS daily_date ON daily(user_id,day);
              CREATE TABLE IF NOT EXISTS materials(user_id TEXT NOT NULL, project_id TEXT NOT NULL, day TEXT NOT NULL,
                item TEXT NOT NULL, value INTEGER NOT NULL, PRIMARY KEY(user_id,project_id,day,item));
              CREATE TABLE IF NOT EXISTS shared_buildings(owner TEXT NOT NULL,id TEXT NOT NULL,server_scope TEXT NOT NULL,
                geometry TEXT NOT NULL,revision INTEGER NOT NULL,data TEXT NOT NULL,writer TEXT NOT NULL,writer_name TEXT NOT NULL,
                lease_until REAL NOT NULL,updated_at TEXT NOT NULL,deleted INTEGER NOT NULL,PRIMARY KEY(owner,id));
              CREATE TABLE IF NOT EXISTS shared_members(owner TEXT NOT NULL,project_id TEXT NOT NULL,user_id TEXT NOT NULL,
                local_id TEXT NOT NULL,PRIMARY KEY(owner,project_id,user_id,local_id));
              PRAGMA user_version=1;
            """)
        os.chmod(self.path, 0o600)

    @contextmanager
    def connect(self):
        db = sqlite3.connect(self.path, timeout=10)
        db.row_factory = sqlite3.Row
        db.execute("PRAGMA journal_mode=WAL")
        db.execute("PRAGMA foreign_keys=ON")
        try:
            yield db
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def ingest(self, user, body):
        if body.get("schema") != SCHEMA:
            raise ValueError("记录协议版本不支持")
        if label(body.get("player"), 16).lower() != user["username"].lower():
            raise PermissionError("当前登录身份与施工玩家不一致")
        project, source = body.get("project", {}), body.get("sourceId", "")
        pid = label(project.get("id"), 36)
        if not ID.fullmatch(pid) or not ID.fullmatch(source):
            raise ValueError("建筑或施工编号错误")
        if str(uuid.UUID(pid)) != pid or str(uuid.UUID(source)) != source:
            raise ValueError("建筑或施工编号错误")
        name = label(project.get("name"), 48)
        phase = label(project.get("phase", "ready"), 80)
        scope = label(project.get("serverScope"), 24)
        sha = label(project.get("sourceHash"), 64)
        if not re.fullmatch(r"[a-f0-9]{24}", scope) or not re.fullmatch(r"[a-f0-9]{64}", sha):
            raise ValueError("建筑来源校验格式错误")
        created = instant(project.get("createdAt")).isoformat()
        updated = instant(project.get("updatedAt")).isoformat()
        rows = body.get("events")
        if not isinstance(rows, list) or len(rows) > 400:
            raise ValueError("每批最多400条记录")
        validated = []
        previous = 0
        for row in rows:
            if not isinstance(row, dict) or set(row) != {"sequence", "at", "type", "detail"}:
                raise ValueError("事件字段不符合协议")
            seq = row["sequence"]
            if type(seq) is not int or seq <= previous or seq > 2**53 - 1:
                raise ValueError("事件序号需要严格递增")
            previous = seq
            when = instant(row["at"])
            kind = label(row["type"], 80)
            if not re.fullmatch(r"[a-z][a-z0-9_]{0,79}", kind):
                raise ValueError("事件类型无效")
            detail = row["detail"]
            if not isinstance(detail, dict) or len(detail) > 30:
                raise ValueError("事件内容无效")
            for key, value in detail.items():
                if key in TEXT_FIELDS:
                    label(value, TEXT_FIELDS[key])
                elif key in NUMBER_FIELDS:
                    maximum = 2**53 - 1 if key in {"requestedAt", "firstItemAt", "allItemsAt", "botReceiptAt"} else 1_000_000_000
                    if type(value) is not int or not (-(2**31) if key in {"layer", "receiptToPickupMs"} else 0) <= value <= maximum:
                        raise ValueError("事件数量无效")
                elif key == "items":
                    if not isinstance(value, dict) or len(value) > 2048 or any(len(k) > 160 or not re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", k) or type(n) is not int or not 0 < n <= 1_000_000 for k, n in value.items()):
                        raise ValueError("物品分类记录无效")
                    if sum(value.values()) != detail.get("placed", 0):
                        raise ValueError("物品分类数量不一致")
                elif key in {"health", "mountHealth", "reach"}:
                    if type(value) not in (int, float) or not math.isfinite(value) or not 0 <= value <= 1_000_000:
                        raise ValueError("观测数值无效")
                else:
                    raise ValueError("不接受聊天、坐标、文件路径或登录凭据等额外字段")
            if kind == "usage_interval":
                list(interval_parts(row))
            if kind == "blocks_confirmed" and detail.get("placed", 0) > detail.get("count", 0):
                raise ValueError("本客户端放置数量不能超过确认完成数量")
            text = canonical(row)
            validated.append((seq, row, when.astimezone(ZONE).date().isoformat(), hashlib.sha256(text.encode()).hexdigest()))
        if shutil.disk_usage(self.path.parent).free < 1024**3:
            raise OSError("云端磁盘空间不足")
        now = dt.datetime.now(dt.timezone.utc).isoformat()
        added = 0
        with self.connect() as db:
            db.execute("INSERT INTO users VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,updated_at=excluded.updated_at",
                       (user["uuid"], user["username"], now))
            old_project = db.execute("SELECT server_scope,source_hash FROM projects WHERE user_id=? AND id=?", (user["uuid"], pid)).fetchone()
            if old_project and (old_project["server_scope"] != scope or old_project["source_hash"] != sha):
                raise ValueError("建筑来源已改变，保留原档案")
            db.execute("""INSERT INTO projects VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(user_id,id) DO UPDATE SET
              name=excluded.name,updated_at=excluded.updated_at,archived=MAX(projects.archived,excluded.archived),phase=excluded.phase
              WHERE excluded.updated_at>=projects.updated_at""",
                       (user["uuid"], pid, name, scope, sha, created, updated, int(project.get("archived") is True), phase))
            for seq, row, day, digest in validated:
                old = db.execute("SELECT digest,project_id FROM events WHERE user_id=? AND source_id=? AND sequence=?",
                                 (user["uuid"], source, seq)).fetchone()
                if old:
                    if old["digest"] != digest or old["project_id"] != pid:
                        raise ValueError("相同事件编号内容不同，原记录已保留")
                    continue
                db.execute("INSERT INTO events(user_id,project_id,source_id,sequence,at,day,type,detail,digest) VALUES(?,?,?,?,?,?,?,?,?)",
                           (user["uuid"], pid, source, seq, row["at"], day, row["type"], canonical(row["detail"]), digest))
                parts = [(day, metrics(row))]
                if row["type"] == "usage_interval":
                    parts += list(interval_parts(row))
                for date, values in parts:
                    for key, value in values.items():
                        if value:
                            db.execute("INSERT INTO daily VALUES(?,?,?,?,?) ON CONFLICT(user_id,project_id,day,metric) DO UPDATE SET value=value+excluded.value",
                                       (user["uuid"], pid, date, key, value))
                if row["type"] == "blocks_confirmed":
                    for item, value in row["detail"].get("items", {}).items():
                        db.execute("INSERT INTO materials VALUES(?,?,?,?,?) ON CONFLICT(user_id,project_id,day,item) DO UPDATE SET value=value+excluded.value", (user["uuid"], pid, day, item, value))
                added += 1
        return {"ok": True, "schema": SCHEMA, "sourceId": source, "acknowledgedThrough": previous,
                "inserted": added, "duplicates": len(rows) - added, "user": {"uuid": user["uuid"], "username": user["username"]}}

    def summary(self, user, query):
        target = query.get("user", [user["uuid"]])[0]
        if "player" in query:
            if not user.get("isAdmin"):
                raise PermissionError("只有管理员可以查询其他玩家")
            name = label(query["player"][0], 16)
            with self.connect() as db:
                found = db.execute("SELECT id FROM users WHERE lower(name)=lower(?)", (name,)).fetchone()
            if not found:
                raise ValueError("该玩家尚未上传施工记录")
            target = found[0]
        if target != user["uuid"] and not user.get("isAdmin"):
            raise PermissionError("只能查看自己的施工记录")
        today = dt.datetime.now(ZONE).date()
        start = dt.date.fromisoformat(query.get("from", [(today - dt.timedelta(days=29)).isoformat()])[0])
        end = dt.date.fromisoformat(query.get("to", [today.isoformat()])[0])
        if not 0 <= (end - start).days <= 365:
            raise ValueError("每日明细一次最多查询366天")
        where, params = ("1=1", []) if target == "all" else ("user_id=?", [target])
        with self.connect() as db:
            account = db.execute("SELECT name FROM users WHERE id=?", (target,)).fetchone()
            lifetime = {r[0]: r[1] for r in db.execute(f"SELECT metric,SUM(value) FROM daily WHERE {where} GROUP BY metric", params)}
            dates = collections.defaultdict(dict)
            for row in db.execute(f"SELECT day,metric,SUM(value) FROM daily WHERE {where} AND day BETWEEN ? AND ? GROUP BY day,metric ORDER BY day", [*params, start.isoformat(), end.isoformat()]):
                dates[row[0]][row[1]] = row[2]
            project_where = "1=1" if target == "all" else "p.user_id=?"
            projects = [dict(r) for r in db.execute(f"""SELECT p.id,p.name,p.created_at,p.updated_at,p.archived,p.phase,
              (SELECT COALESCE(SUM(d.value),0) FROM daily d WHERE d.user_id=p.user_id AND d.project_id=p.id AND d.metric='placedBlocks') placedBlocks,
              (SELECT COALESCE(SUM(d.value),0) FROM daily d WHERE d.user_id=p.user_id AND d.project_id=p.id AND d.metric='activeMillis') activeMillis
              FROM projects p WHERE {project_where} ORDER BY p.updated_at DESC LIMIT 100""", params)]
            items = [dict(r) for r in db.execute(f"SELECT item,SUM(value) count FROM materials WHERE {where} GROUP BY item ORDER BY count DESC LIMIT 50", params)]
            users = []
            if user.get("isAdmin"):
                users = [dict(r) for r in db.execute("SELECT u.id,u.name,COALESCE(SUM(CASE WHEN d.metric='placedBlocks' THEN d.value ELSE 0 END),0) placedBlocks,COALESCE(SUM(CASE WHEN d.metric='activeMillis' THEN d.value ELSE 0 END),0) activeMillis FROM users u LEFT JOIN daily d ON d.user_id=u.id GROUP BY u.id ORDER BY activeMillis DESC LIMIT 200")]
        return {"ok": True, "schema": SCHEMA, "subject": target, "subjectName": "所有用户" if target == "all" else account[0] if account else user["username"], "timezone": "Asia/Shanghai", "from": str(start), "to": str(end),
                "lifetime": lifetime, "byDay": [{"day": k, **v} for k, v in dates.items()], "projects": projects, "users": users, "items": items,
                "definitions": "客户端施工纪念记录；确认完成与本客户端放置分开计数。精确分日计时从0.10.26开始，暂停及未观测的长间隔不计施工时间。"}

    def export(self, user, after=0, limit=400):
        if after < 0 or not 1 <= limit <= 400:
            raise ValueError("导出分页无效")
        with self.connect() as db:
            rows, size, more = [], 0, False
            for record in db.execute("SELECT id,project_id,source_id,sequence,at,day,type,detail FROM events WHERE user_id=? AND id>? ORDER BY id LIMIT ?", (user["uuid"], after, limit)):
                row = dict(record)
                row["detail"] = json.loads(row["detail"])
                length = len(canonical(row).encode())
                if rows and size + length > 1_000_000:
                    more = True
                    break
                rows.append(row)
                size += length
        return {"ok": True, "schema": SCHEMA, "events": rows, "next": rows[-1]["id"] if rows else after, "more": more or len(rows) == limit}

    def checkpoints(self, user, body):
        sources, projects = body.get("sources", []), body.get("projects", [])
        if body.get("schema") != SCHEMA or not isinstance(sources, list) or not isinstance(projects, list) or len(sources) > 400 or len(projects) > 400:
            raise ValueError("记录核对批次无效")
        for value in sources + projects:
            if not isinstance(value, str) or not ID.fullmatch(value) or str(uuid.UUID(value)) != value:
                raise ValueError("记录核对编号无效")
        with self.connect() as db:
            cursors = {source: db.execute("SELECT COALESCE(MAX(sequence),0) FROM events WHERE user_id=? AND source_id=?", (user["uuid"], source)).fetchone()[0] for source in sources}
            present = [project for project in projects if db.execute("SELECT 1 FROM projects WHERE user_id=? AND id=?", (user["uuid"], project)).fetchone()]
        return {"ok": True, "schema": SCHEMA, "sources": cursors, "projects": present}

    def export_projects(self, user, after=0):
        if after < 0:
            raise ValueError("导出分页无效")
        with self.connect() as db:
            rows = [dict(r) for r in db.execute("SELECT rowid cursor,id,name,server_scope,source_hash,created_at,updated_at,archived,phase FROM projects WHERE user_id=? AND rowid>? ORDER BY rowid LIMIT 400", (user["uuid"], after))]
        return {"ok": True, "schema": SCHEMA, "projects": rows, "next": rows[-1]["cursor"] if rows else after, "more": len(rows) == 400}

    def shared_view(self, db, row):
        value = {"project": json.loads(row["data"]), "revision": row["revision"], "writer": row["writer"],
                 "writerName": row["writer_name"], "active": row["lease_until"] > time.time(),
                 "leaseUntil": int(row["lease_until"]), "updatedAt": row["updated_at"], "deleted": bool(row["deleted"])}
        value["activeMillis"] = db.execute("""SELECT COALESCE(SUM(d.value),0) FROM daily d JOIN shared_members m
          ON m.user_id=d.user_id AND m.local_id=d.project_id WHERE m.owner=? AND m.project_id=? AND d.metric='activeMillis'""",
                                          (row["owner"], row["id"])).fetchone()[0]
        return value

    def shared_list(self, user, server, after=0):
        owner = shared_owner(user)
        if not re.fullmatch(r"[a-f0-9]{24}", server) or not 0 <= after <= 9_007_199_254_740_991:
            raise ValueError("建筑同步范围无效")
        with self.connect() as db:
            rows = db.execute("SELECT rowid cursor,* FROM shared_buildings WHERE owner=? AND server_scope=? AND rowid>? ORDER BY rowid LIMIT 16", (owner, server, after)).fetchall()
            projects = [self.shared_view(db, row) for row in rows]
        return {"ok": True, "schema": 1, "owner": owner, "projects": projects, "next": rows[-1]["cursor"] if rows else after, "more": len(rows) == 16}

    def shared_save(self, user, body):
        owner = shared_owner(user)
        project, local = shared_payload(body)
        pid = project["id"]
        geometry = hashlib.sha256(canonical({key: project[key] for key in ("serverScope", "dimension", "sourceHash", "transform")}).encode()).hexdigest()
        active = body.get("active") is True
        deleted = body.get("deleted") is True
        now = time.time()
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            old = db.execute("SELECT * FROM shared_buildings WHERE owner=? AND id=?", (owner, pid)).fetchone()
            if old and old["deleted"] and not deleted:
                raise SyncConflict("此建筑已从 QQ 同步空间删除，原记录保留；需要重建时请新建建筑")
            if not old and db.execute("SELECT 1 FROM shared_buildings WHERE owner=? AND geometry=? AND deleted=0", (owner, geometry)).fetchone():
                raise SyncConflict("此工地已存在共享建筑，请先同步现有建筑")
            if old and old["geometry"] != geometry:
                raise ValueError("此建筑的工地或投影已变化，请新建建筑")
            if old and not deleted and body.get("supportsMaterialRules") is not True and json.loads(old["data"])["placement"].get("materialRules"):
                raise SyncConflict("此建筑已调整材料，请更新支持材料调整的 TSL Hub 再开工")
            if old and old["writer"] != user["uuid"] and old["lease_until"] > now:
                raise SyncConflict("此建筑正在由账号 " + old["writer_name"] + " 施工；其他建筑可独立开工")
            if (old["revision"] if old else 0) != body["revision"]:
                raise SyncConflict("建筑缓存已被其他账号更新，请先同步后继续")
            if not old and db.execute("SELECT COUNT(*) FROM shared_buildings WHERE owner=?", (owner,)).fetchone()[0] >= 1024:
                raise ValueError("QQ 建筑数量已达上限")
            revision = (old["revision"] if old else 0) + 1
            updated = dt.datetime.now(dt.timezone.utc).isoformat()
            db.execute("""INSERT INTO shared_buildings VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(owner,id) DO UPDATE SET
              revision=excluded.revision,data=excluded.data,writer=excluded.writer,writer_name=excluded.writer_name,
              lease_until=excluded.lease_until,updated_at=excluded.updated_at,deleted=excluded.deleted""",
                       (owner, pid, project["serverScope"], geometry, revision, canonical(project), user["uuid"], user["username"], now + 180 if active and not deleted else 0, updated, int(deleted)))
            db.execute("INSERT OR IGNORE INTO shared_members VALUES(?,?,?,?)", (owner, pid, user["uuid"], local))
            row = db.execute("SELECT * FROM shared_buildings WHERE owner=? AND id=?", (owner, pid)).fetchone()
            result = self.shared_view(db, row)
        return {"ok": True, "schema": 1, "owner": owner, **result}


class Identity:
    def __init__(self):
        self.cache, self.lock = {}, threading.Lock()

    def verify(self, authorization):
        cookie = authorization.removeprefix("Bearer ")
        if not authorization.startswith("Bearer ") or not re.fullmatch(r"cs_sid=[A-Za-z0-9_-]{1,256}", cookie):
            raise PermissionError("请先登录TSL云仓")
        key, now = hashlib.sha256(cookie.encode()).hexdigest(), time.monotonic()
        with self.lock:
            cached = self.cache.get(key)
            if cached and cached[0] > now:
                return cached[1]
        request = urllib.request.Request(AUTH_URL, headers={"Cookie": cookie, "Accept": "application/json"})
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, *_args, **_kwargs):
                raise PermissionError("云仓身份验证地址发生跳转，已停止转发凭据")
        try:
            with urllib.request.build_opener(NoRedirect).open(request, timeout=10) as response:
                raw = response.read(128_001)
                if len(raw) > 128_000:
                    raise OSError("身份验证响应过大")
                value = json.loads(raw)
        except urllib.error.HTTPError as error:
            if error.code in (401, 403):
                raise PermissionError("云仓登录已过期") from error
            raise
        user = value.get("user", {})
        if not value.get("ok") or not value.get("loggedIn") or not user.get("uuid") or not user.get("username"):
            raise PermissionError("云仓登录已过期")
        result = {"uuid": label(user["uuid"], 80), "username": label(user["username"], 16), "isAdmin": user.get("isAdmin") is True}
        with self.lock:
            if len(self.cache) >= 1000:
                self.cache.clear()
            self.cache[key] = (now + 30, result)
        return result

    def shared_user(self, authorization):
        user = dict(self.verify(authorization))
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, *_args, **_kwargs):
                raise PermissionError("QQ 绑定验证地址发生跳转，已停止转发凭据")
        request = urllib.request.Request(BINDING_URL, headers={"Authorization": authorization, "Accept": "application/json"})
        try:
            with urllib.request.build_opener(NoRedirect).open(request, timeout=10) as response:
                raw = response.read(128_001)
                if len(raw) > 128_000:
                    raise OSError("QQ 绑定验证响应过大")
                preferences = json.loads(raw)
        except urllib.error.HTTPError as error:
            if error.code in (401, 403):
                raise PermissionError("请先完成当前游戏账号的 QQ 绑定") from error
            raise
        if not preferences.get("ok") or str(preferences.get("player", "")).lower() != user["username"].lower():
            raise PermissionError("QQ 绑定与当前游戏账号不一致")
        user["qq"] = preferences.get("qq", "")
        shared_owner(user)
        return user


def handler(archive, identity):
    limits, limit_lock = {}, threading.Lock()
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass  # Never log authentication headers, user data or query strings.

        def do_GET(self):
            self.handle_request()

        def do_POST(self):
            self.handle_request()

        def handle_request(self):
            from urllib.parse import urlsplit, parse_qs
            stage = "authenticate"
            try:
                url = urlsplit(self.path)
                if self.command == "GET" and url.path == "/health":
                    return self.reply(200, {"ok": True, "service": "tsl-build-records", "schema": SCHEMA})
                authorization = self.headers.get("Authorization", "")
                user = identity.shared_user(authorization) if url.path == "/shared-buildings" else identity.verify(authorization)
                if self.command == "GET" and url.path == "/identity":
                    # The construction warehouse needs only the verified player, never OP or QQ data.
                    return self.reply(200, {"ok": True, "username": user["username"], "uuid": user["uuid"]})
                stage = url.path if url.path in {"/events", "/checkpoints", "/summary", "/export", "/project-export", "/shared-buildings"} else "unknown_route"
                query = parse_qs(url.query)
                if self.command == "GET" and url.path == "/shared-buildings":
                    return self.reply(200, archive.shared_list(user, query.get("server", [""])[0], int(query.get("after", [0])[0])))
                if self.command == "GET" and url.path == "/summary":
                    return self.reply(200, archive.summary(user, query))
                if self.command == "GET" and url.path == "/export":
                    return self.reply(200, archive.export(user, int(query.get("after", [0])[0])))
                if self.command == "GET" and url.path == "/project-export":
                    return self.reply(200, archive.export_projects(user, int(query.get("after", [0])[0])))
                if self.command == "POST" and url.path in {"/events", "/checkpoints", "/shared-buildings"}:
                    now = time.monotonic()
                    with limit_lock:
                        if len(limits) > 1000:
                            limits.clear()
                        recent = limits.setdefault((user["uuid"], url.path), collections.deque())
                        while recent and recent[0] < now - 60:
                            recent.popleft()
                        if len(recent) >= (600 if url.path == "/checkpoints" else 120):
                            return self.reply(429, {"ok": False, "error": "记录同步较频繁，稍后自动补传"})
                        recent.append(now)
                    length = int(self.headers.get("Content-Length", "0"))
                    if not 1 <= length <= 262_144:
                        return self.reply(413, {"ok": False, "error": "记录批次大小无效"})
                    self.connection.settimeout(15)
                    body = json.loads(self.rfile.read(length))
                    if url.path == "/shared-buildings":
                        return self.reply(200, archive.shared_save(user, body))
                    return self.reply(200, archive.ingest(user, body) if url.path == "/events" else archive.checkpoints(user, body))
                self.reply(404, {"ok": False, "error": "记录接口不存在"})
            except PermissionError as error:
                self.reply(403, {"ok": False, "error": str(error)})
            except SyncConflict as error:
                self.reply(409, {"ok": False, "error": str(error)})
            except (ValueError, KeyError, TypeError, AttributeError) as error:
                self.reply(400, {"ok": False, "error": str(error)[:180]})
            except (OSError, sqlite3.Error, urllib.error.URLError) as error:
                print(canonical({"type": "records_unavailable", "stage": stage, "errorType": type(error).__name__, "httpStatus": getattr(error, "code", None)}), file=sys.stderr, flush=True)
                self.reply(503, {"ok": False, "error": "记录服务暂时不可用，本地记录可稍后补传"})

        def reply(self, status, value):
            body = canonical(value).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            self.wfile.write(body)
    return Handler


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--database", default="/var/lib/tsl-build-records/records.sqlite3")
    parser.add_argument("--port", type=int, default=18026)
    args = parser.parse_args()
    server = ThreadingHTTPServer(("127.0.0.1", args.port), handler(Archive(args.database), Identity()))
    server.daemon_threads = True
    server.serve_forever()


if __name__ == "__main__":
    main()
