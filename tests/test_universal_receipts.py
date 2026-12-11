import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import build_universal_support as support
from build_universal_support import check_printer_receipt


class PrinterReceiptTest(unittest.TestCase):
    def test_observed_coverage(self):
        for game,requested,installed in [('26.2',True,False),('26.1.2',True,True),('26.3',True,True),('26.3',False,False),('1.21',True,False)]:
            with self.subTest(game=game,requested=requested):
                check_printer_receipt(dict(minecraft=game,printerRequested=requested,printerInstalled=installed,printer=installed),requested)

    def test_false_or_missing_evidence_is_rejected(self):
        expected=dict(minecraft='26.2',printerRequested=True,printerInstalled=False,printer=False,passed=True)
        for row in [dict(minecraft='26.2',printer=True,passed=True),dict(expected,printer=True),dict(expected,printer=True,printerInstalled=True),
                    dict(expected,printerRequested=False),dict(expected,minecraft='26.3')]:
            with self.subTest(row=row),self.assertRaises(ValueError):
                check_printer_receipt(row,True)

    def test_validation_and_release_require_the_whole_matrix(self):
        with tempfile.TemporaryDirectory() as directory,patch.object(support,'WORK',Path(directory)):
            path=support.WORK/'test-printer-receipt.json'
            rows=[dict(minecraft=game,printerRequested=True,printerInstalled=game!='26.2',printer=game!='26.2',passed=True) for game in support.OPTIONAL_TARGETS]
            path.write_text(json.dumps(dict(sha256='artifact',results=rows)))
            self.assertEqual(support.checked_fabric_results(True,'artifact'),rows)
            with self.assertRaises(ValueError):support.checked_fabric_results(True,'other')
            path.write_text(json.dumps(dict(sha256='artifact',results=rows[:-1])))
            with self.assertRaises(ValueError):support.checked_fabric_results(True,'artifact')
