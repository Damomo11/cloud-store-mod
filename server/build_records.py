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
TEXT_FIELDS = {"phase": 80, "step": 120, "item": 160, "clientVersion": 64, "minecraft": 32,
               "code": 80, "protocol": 80, "outcome": 80}
NUMBER_FIELDS = {"count", "placed", "amount", "itemTypes", "elapsedMs", "receiptToPickupMs", "retry",
                 "layer", "remaining", "activeMillis", "unobservedMillis", "requestedItems", "expectedTypes"}
NUMBER_FIELDS |= {"requestedAt", "firstItemAt", "allItemsAt", "botReceiptAt", "received"}
ID = re.compile(r"[a-f0-9-]{36}\Z")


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
                user = identity.verify(self.headers.get("Authorization", ""))
                stage = url.path if url.path in {"/events", "/checkpoints", "/summary", "/export", "/project-export"} else "unknown_route"
                query = parse_qs(url.query)
                if self.command == "GET" and url.path == "/summary":
                    return self.reply(200, archive.summary(user, query))
                if self.command == "GET" and url.path == "/export":
                    return self.reply(200, archive.export(user, int(query.get("after", [0])[0])))
                if self.command == "GET" and url.path == "/project-export":
                    return self.reply(200, archive.export_projects(user, int(query.get("after", [0])[0])))
                if self.command == "POST" and url.path in {"/events", "/checkpoints"}:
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
                    return self.reply(200, archive.ingest(user, body) if url.path == "/events" else archive.checkpoints(user, body))
                self.reply(404, {"ok": False, "error": "记录接口不存在"})
            except PermissionError as error:
                self.reply(403, {"ok": False, "error": str(error)})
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
