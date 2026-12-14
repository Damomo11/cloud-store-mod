import copy
from concurrent.futures import ThreadPoolExecutor
import datetime as dt
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import tempfile
import threading
import unittest
from unittest.mock import patch
import uuid

import build_records as service


class BuildingSyncTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.archive = service.Archive(Path(self.temp.name) / "records.sqlite3")
        self.a = {"uuid": str(uuid.uuid4()), "username": "BuilderA", "qq": "123456789"}
        self.b = {"uuid": str(uuid.uuid4()), "username": "BuilderB", "qq": "123456789"}
        self.other = {"uuid": str(uuid.uuid4()), "username": "Other", "qq": "987654321"}
        self.server = "a" * 24

    def tearDown(self):
        self.temp.cleanup()

    def body(self, x=10):
        return {"schema": 1, "revision": 0, "localId": str(uuid.uuid4()), "active": False,
                "project": {"id": str(uuid.uuid4()), "name": "Shared palace", "serverScope": self.server,
                            "dimension": "minecraft:overworld", "sourceHash": "b" * 64,
                            "transform": f"|BlockPos{{x={x},y=64,z=10}}NONE", "fileName": "palace.litematic",
                            "createdAt": dt.datetime.now(dt.timezone.utc).isoformat(), "phase": "paused",
                            "placement": {"name": "palace", "origin": [x, 64, 10], "rotation": "NONE", "mirror": "NONE", "placements": []},
                            "cache": {"scanComplete": True, "totalTargets": 100, "remaining": 80, "confirmed": 20,
                                      "layer": 64, "materials": {"minecraft:stone": 80}, "materialItems": ["minecraft:stone"]}}}

    def test_same_qq_shares_cache_other_qq_cannot_read(self):
        body = self.body()
        result = self.archive.shared_save(self.a, body)
        page = self.archive.shared_list(self.b, self.server)
        self.assertEqual(page["projects"][0]["project"]["cache"]["materials"], {"minecraft:stone": 80})
        self.assertEqual(result["owner"], page["owner"])
        self.assertEqual(self.archive.shared_list(self.other, self.server)["projects"], [])
        forged = copy.deepcopy(body)
        forged["revision"] = 1
        forged["qq"] = self.a["qq"]
        with self.assertRaises(service.SyncConflict):
            self.archive.shared_save(self.other, forged)
        with self.assertRaises(PermissionError):
            self.archive.shared_list({**self.b, "qq": ""}, self.server)

    def test_material_rules_roundtrip_restore_and_old_client_guard(self):
        body = self.body()
        rules = {"minecraft:diamond_ore": "minecraft:air", "minecraft:stone": "minecraft:cobblestone"}
        body["supportsMaterialRules"] = True
        placement = body["project"]["placement"]
        placement["materialRules"] = rules
        self.archive.shared_save(self.a, body)
        page = self.archive.shared_list(self.b, self.server)
        self.assertEqual(page["projects"][0]["project"]["placement"]["materialRules"], rules)
        body["revision"] = 1
        del placement["materialRules"]
        del body["supportsMaterialRules"]
        with self.assertRaises(service.SyncConflict):
            self.archive.shared_save(self.b, body)
        body["supportsMaterialRules"] = True
        for invalid in ({"diamond": "minecraft:air"}, {"minecraft:a": "minecraft:b", "minecraft:b": "minecraft:a"},
                        {"minecraft:stone": []}, {"minecraft:air": "minecraft:stone"}):
            placement["materialRules"] = invalid
            with self.assertRaises(ValueError):
                self.archive.shared_save(self.b, body)
        del placement["materialRules"]
        self.archive.shared_save(self.b, body)
        self.assertNotIn("materialRules", self.archive.shared_list(self.a, self.server)["projects"][0]["project"]["placement"])

    def test_different_buildings_can_run_concurrently(self):
        first, second = self.body(10), self.body(100)
        first["active"] = second["active"] = True
        barrier = threading.Barrier(2)
        def save(user, body):
            barrier.wait(timeout=5)
            return self.archive.shared_save(user, body)
        with ThreadPoolExecutor(max_workers=2) as pool:
            one = pool.submit(save, self.a, first)
            two = pool.submit(save, self.b, second)
            one.result(timeout=10)
            two.result(timeout=10)
        rows = self.archive.shared_list(self.a, self.server)["projects"]
        self.assertEqual(len(rows), 2)
        self.assertTrue(all(row["active"] for row in rows))
        self.assertEqual({row["writer"] for row in rows}, {self.a["uuid"], self.b["uuid"]})

    def test_lease_wire_time_is_an_exact_integer_for_the_client(self):
        body = self.body()
        body["active"] = True
        result = self.archive.shared_save(self.a, body)
        self.assertIs(type(result["leaseUntil"]), int)
        ttl = result["leaseUntil"] - dt.datetime.fromisoformat(result["updatedAt"]).timestamp()
        self.assertGreater(ttl, 179)
        self.assertLessEqual(ttl, 180)
        self.assertIs(type(self.archive.shared_list(self.b, self.server)["projects"][0]["leaseUntil"]), int)

    def test_delayed_renewal_preserves_exclusive_building_until_expiry(self):
        body = self.body()
        body["active"] = True
        with patch.object(service.time, "time", return_value=1000):
            self.archive.shared_save(self.a, body)
        body["revision"] = 1
        with patch.object(service.time, "time", return_value=1075):
            self.assertTrue(self.archive.shared_list(self.a, self.server)["projects"][0]["active"])
            with self.assertRaises(service.SyncConflict):
                self.archive.shared_save(self.b, body)
            renewed = self.archive.shared_save(self.a, body)
            self.assertEqual(renewed["leaseUntil"], 1255)
        body["revision"] = 2
        with patch.object(service.time, "time", return_value=1200):
            with self.assertRaises(service.SyncConflict):
                self.archive.shared_save(self.b, body)
        with patch.object(service.time, "time", return_value=1256):
            acquired = self.archive.shared_save(self.b, body)
            self.assertEqual(acquired["writer"], self.b["uuid"])

    def test_handoff_and_compare_revision_prevent_old_progress_overwrite(self):
        body = self.body()
        body["active"] = True
        self.archive.shared_save(self.a, body)
        handoff = copy.deepcopy(body)
        handoff["localId"] = str(uuid.uuid4())
        handoff["revision"] = 1
        with self.assertRaises(service.SyncConflict):
            self.archive.shared_save(self.b, handoff)
        body["active"] = False
        body["revision"] = 1
        self.archive.shared_save(self.a, body)
        handoff["revision"] = 2
        handoff["project"]["cache"].update(remaining=50, confirmed=50, materials={"minecraft:stone": 50})
        self.archive.shared_save(self.b, handoff)
        with self.archive.connect() as db:
            db.execute("UPDATE shared_buildings SET lease_until=0")
        with self.assertRaises(service.SyncConflict):
            self.archive.shared_save(self.a, body)
        self.assertEqual(self.archive.shared_list(self.a, self.server)["projects"][0]["project"]["cache"]["remaining"], 50)

    def test_transform_and_source_identity_are_immutable(self):
        body = self.body()
        self.archive.shared_save(self.a, body)
        changed = copy.deepcopy(body)
        changed["revision"] = 1
        changed["project"]["sourceHash"] = "c" * 64
        with self.assertRaises(ValueError):
            self.archive.shared_save(self.a, changed)
        duplicate = self.body()
        with self.assertRaises(service.SyncConflict):
            self.archive.shared_save(self.b, duplicate)

    def test_sync_has_no_files_sessions_orders_or_inventory(self):
        body = self.body()
        body["project"]["placement"]["schematic"] = "/private/secret.litematic"
        body["project"]["order"] = {"requestId": "do-not-copy"}
        body["project"]["inventory"] = {"minecraft:diamond": 64}
        body["project"]["sessionCookie"] = "do-not-copy"
        result = self.archive.shared_save(self.a, body)
        raw = json.dumps(result)
        self.assertNotIn("/private/", raw)
        self.assertNotIn("do-not-copy", raw)
        self.assertNotIn("minecraft:diamond", raw)
        body["project"]["fileName"] = "../secret.litematic"
        with self.assertRaises(ValueError):
            self.archive.shared_save(self.a, body)

    def test_deletion_is_tombstoned_and_cannot_be_resurrected(self):
        body = self.body()
        self.archive.shared_save(self.a, body)
        body.update(revision=1, deleted=True)
        self.archive.shared_save(self.b, body)
        self.assertTrue(self.archive.shared_list(self.a, self.server)["projects"][0]["deleted"])
        body.update(revision=2, deleted=False)
        with self.assertRaises(service.SyncConflict):
            self.archive.shared_save(self.a, body)

    def test_material_validation_and_partial_scan_are_preserved(self):
        body = self.body()
        body["project"]["cache"].update(scanComplete=False, unknown=4)
        result = self.archive.shared_save(self.a, body)
        self.assertFalse(result["project"]["cache"]["scanComplete"])
        self.assertEqual(result["project"]["cache"]["unknown"], 4)
        for amount in (-1, True, 1.5, 1_000_000_001):
            bad = self.body(100)
            bad["project"]["cache"]["materials"]["minecraft:stone"] = amount
            with self.assertRaises(ValueError):
                self.archive.shared_save(self.a, bad)

    def test_time_aggregates_both_accounts_without_copying_journals(self):
        first = self.body()
        self.archive.shared_save(self.a, first)
        second = copy.deepcopy(first)
        second.update(revision=1, localId=str(uuid.uuid4()))
        self.archive.shared_save(self.b, second)
        with self.archive.connect() as db:
            for user, local, amount in ((self.a, first["localId"], 1000), (self.b, second["localId"], 2000), (self.other, first["localId"], 9000)):
                db.execute("INSERT INTO daily VALUES(?,?,?,?,?)", (user["uuid"], local, "2026-12-11", "activeMillis", amount))
        self.assertEqual(self.archive.shared_list(self.b, self.server)["projects"][0]["activeMillis"], 3000)

    def test_invalid_protocol_and_metadata_are_rejected(self):
        for key, invalid in (("schema", True), ("revision", True), ("active", "true"), ("deleted", 1), ("project", [])):
            body = self.body()
            body[key] = invalid
            with self.assertRaises(ValueError):
                self.archive.shared_save(self.a, body)
        body = self.body()
        body["project"]["placement"]["placements"] = [None]
        with self.assertRaises(ValueError):
            self.archive.shared_save(self.a, body)

    def test_pagination_and_server_scope(self):
        for index in range(17):
            self.archive.shared_save(self.a, self.body(10 + index))
        foreign_server = self.body(1000)
        foreign_server["project"]["serverScope"] = "c" * 24
        self.archive.shared_save(self.a, foreign_server)
        first = self.archive.shared_list(self.b, self.server)
        second = self.archive.shared_list(self.b, self.server, first["next"])
        self.assertEqual(len(first["projects"]), 16)
        self.assertTrue(first["more"])
        self.assertEqual(len(second["projects"]), 1)
        self.assertFalse(second["more"])
        self.assertTrue(all(row["project"]["serverScope"] == self.server for row in first["projects"] + second["projects"]))


class BindingVerificationTests(unittest.TestCase):
    def setUp(self):
        self.preferences = {"ok": True, "player": "BuilderA", "qq": "123456789"}
        self.redirect = False
        self.captured = 0
        owner = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_GET(self):
                if self.path == "/capture":
                    owner.captured += 1
                if owner.redirect:
                    self.send_response(302)
                    self.send_header("Location", "/capture")
                    self.end_headers()
                    return
                self.send_response(200)
                self.end_headers()
                self.wfile.write(json.dumps(owner.preferences).encode())

        self.http = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.http.serve_forever, daemon=True)
        self.thread.start()
        self.before = service.BINDING_URL
        service.BINDING_URL = f"http://127.0.0.1:{self.http.server_port}/preferences"
        self.identity = service.Identity()
        self.identity.verify = lambda _: {"uuid": str(uuid.uuid4()), "username": "BuilderA"}

    def tearDown(self):
        service.BINDING_URL = self.before
        self.http.shutdown()
        self.http.server_close()

    def test_only_server_confirmed_binding_is_used(self):
        self.assertEqual(self.identity.shared_user("Bearer fixture")["qq"], "123456789")
        self.preferences["qq"] = ""
        with self.assertRaises(PermissionError):
            self.identity.shared_user("Bearer fixture")
        self.preferences.update(qq="123456789", player="Other")
        with self.assertRaises(PermissionError):
            self.identity.shared_user("Bearer fixture")

    def test_binding_redirect_does_not_forward_credentials(self):
        self.redirect = True
        with self.assertRaises(PermissionError):
            self.identity.shared_user("Bearer fixture")
        self.assertEqual(self.captured, 0)


if __name__ == "__main__":
    unittest.main()
