import copy
import datetime as dt
import json
from pathlib import Path
import tempfile
import unittest
import uuid
import gzip
import sqlite3
import threading
import urllib.request
import urllib.error
from http.server import ThreadingHTTPServer

from build_records import Archive, handler
from backup_records import backup


class RecordsTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.archive = Archive(Path(self.directory.name) / "records.sqlite3")
        self.user = {"uuid": str(uuid.uuid4()), "username": "Builder", "isAdmin": False}
        self.body = {"schema": 1, "player": "Builder", "sourceId": str(uuid.uuid4()),
                     "project": {"id": str(uuid.uuid4()), "name": "宝塔", "serverScope": "a" * 24,
                                 "sourceHash": "b" * 64, "createdAt": "2026-12-01T00:00:00Z", "updatedAt": "2026-12-03T16:01:00Z", "phase": "print"},
                     "events": [{"sequence": 1, "at": "2026-12-03T16:00:00Z", "type": "started", "detail": {}},
                                {"sequence": 2, "at": "2026-12-03T16:00:02Z", "type": "usage_interval", "detail": {"phase": "print", "activeMillis": 5000}},
                                {"sequence": 3, "at": "2026-12-03T16:00:03Z", "type": "blocks_confirmed", "detail": {"count": 9, "placed": 8, "items": {"minecraft:stone": 8}}}]}

    def tearDown(self):
        self.directory.cleanup()

    def summary(self, identity=None, **query):
        return self.archive.summary(identity or self.user, {k: [v] for k, v in query.items()})

    def test_duplicates_and_midnight(self):
        self.assertEqual(self.archive.ingest(self.user, self.body)["inserted"], 3)
        self.assertEqual(self.archive.ingest(self.user, self.body)["duplicates"], 3)
        result = self.summary()
        self.assertEqual(result["lifetime"]["confirmedBlocks"], 9)
        self.assertEqual(result["lifetime"]["placedBlocks"], 8)
        self.assertEqual(result["lifetime"]["activeMillis"], 5000)
        days = {v["day"]: v for v in result["byDay"]}
        self.assertEqual(days["2026-12-03"]["activeMillis"], 3000)
        self.assertEqual(days["2026-12-04"]["activeMillis"], 2000)
        self.assertEqual(result["items"], [{"item": "minecraft:stone", "count": 8}])

    def test_atomic_conflict_preserves_original(self):
        self.archive.ingest(self.user, self.body)
        changed = copy.deepcopy(self.body)
        changed["events"][1]["detail"]["activeMillis"] = 7000
        with self.assertRaises(ValueError):
            self.archive.ingest(self.user, changed)
        self.assertEqual(self.summary()["lifetime"]["activeMillis"], 5000)
        invalid = copy.deepcopy(self.body)
        invalid["sourceId"] = str(uuid.uuid4())
        invalid["events"][-1]["detail"]["token"] = "secret"
        with self.assertRaises(ValueError):
            self.archive.ingest(self.user, invalid)
        self.assertEqual(len(self.archive.export(self.user)["events"]), 3)

    def test_identity_and_permissions(self):
        other = {"uuid": str(uuid.uuid4()), "username": "Other"}
        with self.assertRaises(PermissionError):
            self.archive.ingest(other, self.body)
        self.archive.ingest(self.user, self.body)
        with self.assertRaises(PermissionError):
            self.summary(other, user=self.user["uuid"])
        with self.assertRaises(PermissionError):
            self.summary(other, user="all")
        self.assertEqual(self.archive.export(other)["events"], [])
        admin = {**other, "isAdmin": True}
        self.assertEqual(self.summary(admin, user="all")["lifetime"]["placedBlocks"], 8)

    def test_late_conflict_rolls_back_new_facts(self):
        initial = copy.deepcopy(self.body)
        initial["events"] = initial["events"][2:]
        self.archive.ingest(self.user, initial)
        incoming = copy.deepcopy(self.body)
        incoming["events"][2]["detail"]["count"] = 10
        with self.assertRaises(ValueError):
            self.archive.ingest(self.user, incoming)
        self.assertEqual(len(self.archive.export(self.user)["events"]), 1)
        self.assertNotIn("activeMillis", self.summary()["lifetime"])

    def test_restart_archive_and_paging(self):
        self.archive.ingest(self.user, self.body)
        reloaded = Archive(self.archive.path)
        page = reloaded.export(self.user, limit=2)
        self.assertEqual(len(page["events"]), 2)
        self.assertTrue(page["more"])
        self.assertEqual(len(reloaded.export(self.user, after=page["next"])["events"]), 1)
        self.body["project"]["archived"] = True
        self.body["project"]["updatedAt"] = "2026-12-03T16:02:00Z"
        self.body["events"] = []
        reloaded.ingest(self.user, self.body)
        self.assertTrue(self.summary()["projects"][0]["archived"])
        self.assertEqual(self.summary()["lifetime"]["placedBlocks"], 8)

    def test_long_gap_and_invalid_interval(self):
        self.body["events"] = [{"sequence": 1, "at": "2026-12-03T16:01:00Z", "type": "usage_interval", "detail": {"phase": "supply", "activeMillis": 0, "unobservedMillis": 60000}}]
        self.archive.ingest(self.user, self.body)
        self.assertNotIn("activeMillis", self.summary()["lifetime"])
        self.assertEqual(self.summary()["lifetime"]["unobservedMillis"], 60000)
        self.body["events"][0]["detail"]["activeMillis"] = 600000
        with self.assertRaises(ValueError):
            self.archive.ingest(self.user, self.body)

    def test_controller_phase_names_match_time_buckets(self):
        for sequence, phase in enumerate(("fly", "recover_flight", "confirm", "back", "unpack", "choose"), 1):
            self.body["events"] = [{"sequence": sequence, "at": "2026-12-03T16:01:00Z", "type": "usage_interval", "detail": {"phase": phase, "activeMillis": 1000}}]
            self.archive.ingest(self.user, self.body)
        total = self.summary()["lifetime"]
        self.assertEqual(total["movingMillis"], 2000)
        for metric in ("printingMillis", "supplyMillis", "inventoryMillis", "verificationMillis"):
            self.assertEqual(total[metric], 1000)
        self.assertEqual(total["activeMillis"], 6000)

    def test_state_and_refill_facts_survive_duplicate_upload(self):
        self.body["events"] = [
            {"sequence": 1, "at": "2026-12-03T16:01:00Z", "type": "state_transition", "detail": {"phase": "supply", "step": "back", "elapsedMs": 1500, "count": 7, "code": "fsm_v1"}},
            {"sequence": 2, "at": "2026-12-03T16:01:01Z", "type": "supply_window_v2", "detail": {"count": 12, "amount": 7680, "itemTypes": 1}},
            {"sequence": 3, "at": "2026-12-03T16:01:02Z", "type": "empty_box_received_v1", "detail": {"amount": 4, "elapsedMs": 6000}},
            {"sequence": 4, "at": "2026-12-03T16:01:03Z", "type": "supply_cycle_finished_v1", "detail": {"retry": 6, "remaining": 0, "outcome": "window_ready"}},
        ]
        self.archive.ingest(self.user, self.body)
        self.assertEqual(self.archive.ingest(self.user, self.body)["duplicates"], 4)
        total = self.summary()["lifetime"]
        self.assertEqual((total["stateTransitions"], total["supplyWindows"], total["emptyBoxesReceived"], total["supplyCycles"]), (1, 1, 4, 1))
        self.assertNotIn("activeMillis", total)  # State dwell is not a second source of active time.
        exported = self.archive.export(self.user)
        self.assertEqual(exported["events"][0]["detail"]["step"], "back")

    def test_checkpoints_and_admin_name_lookup(self):
        self.archive.ingest(self.user, self.body)
        check = {"schema": 1, "sources": [self.body["sourceId"]], "projects": [self.body["project"]["id"]]}
        result = self.archive.checkpoints(self.user, check)
        self.assertEqual(result["sources"][self.body["sourceId"]], 3)
        other = {"uuid": str(uuid.uuid4()), "username": "Other"}
        self.assertEqual(self.archive.checkpoints(other, check)["sources"][self.body["sourceId"]], 0)
        self.assertEqual(self.archive.checkpoints(other, check)["projects"], [])
        with self.assertRaises(PermissionError):
            self.summary(other, player="Builder")
        self.assertEqual(self.summary({**other, "isAdmin": True}, player="builder")["lifetime"]["placedBlocks"], 8)

    def test_complete_project_export_and_backup(self):
        self.archive.ingest(self.user, self.body)
        self.assertEqual(self.archive.export_projects(self.user)["projects"][0]["name"], "宝塔")
        target = backup(self.archive.path, Path(self.directory.name) / "backups")
        restore = Path(self.directory.name) / "restore.sqlite3"
        restore.write_bytes(gzip.decompress(target.read_bytes()))
        with sqlite3.connect(restore) as db:
            self.assertEqual(db.execute("PRAGMA integrity_check").fetchone()[0], "ok")
            self.assertEqual(db.execute("SELECT COUNT(*) FROM events").fetchone()[0], 3)

    def test_http_auth_ingest_and_export(self):
        user = self.user
        class Identity:
            def verify(self, authorization):
                if authorization != "Bearer fixture":
                    raise PermissionError("未登录")
                return user
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler(self.archive, Identity()))
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        endpoint = "http://127.0.0.1:" + str(server.server_port)
        try:
            with urllib.request.urlopen(endpoint + "/health") as response:
                self.assertTrue(json.load(response)["ok"])
            with self.assertRaises(urllib.error.HTTPError) as rejected:
                urllib.request.urlopen(endpoint + "/summary")
            self.assertEqual(rejected.exception.code, 403)
            rejected.exception.close()
            with self.assertRaises(urllib.error.HTTPError) as rejected:
                urllib.request.urlopen(endpoint + "/identity")
            self.assertEqual(rejected.exception.code, 403)
            rejected.exception.close()
            identity = urllib.request.Request(endpoint + "/identity?player=AnotherUser", headers={"Authorization": "Bearer fixture"})
            with urllib.request.urlopen(identity) as response:
                self.assertEqual(json.load(response), {"ok": True, "username": user["username"], "uuid": user["uuid"]})
            for expected in (3, 0):
                request = urllib.request.Request(endpoint + "/events", json.dumps(self.body).encode(), {"Authorization": "Bearer fixture", "Content-Type": "application/json"})
                with urllib.request.urlopen(request) as response:
                    self.assertEqual(json.load(response)["inserted"], expected)
            with urllib.request.urlopen(urllib.request.Request(endpoint + "/export?after=0", headers={"Authorization": "Bearer fixture"})) as response:
                self.assertEqual(len(json.load(response)["events"]), 3)
        finally:
            server.shutdown()
            server.server_close()
            thread.join()


if __name__ == "__main__":
    unittest.main()
