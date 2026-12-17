#!/usr/bin/env python3
"""Offline tests only. Does not connect to Minecraft or start a flight."""
from pathlib import Path
import subprocess
import argparse
import os
import sys
from test_targets import TARGETS, compiled_target, production_sources

root = Path(__file__).resolve().parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--minecraft', choices=(*TARGETS,'all'), default='all')
parser.add_argument('--targets-only', action='store_true', help='run all per-version suites without the shared installer, server and loopback login suites')
args = parser.parse_args()
if not args.targets_only:
    subprocess.run(['python3', '-m', 'unittest', 'discover', '-s', str(root/'tests'), '-p', 'test_universal_receipts.py'], cwd=root, check=True)
    subprocess.run(['python3', str(root / 'test-installer.py')], check=True)
    subprocess.run(['python3', str(root / 'test-login.py')], check=True)
    subprocess.run(['python3','-m','unittest','discover','-s',str(root/'server'),'-p','test_*.py'],check=True)
    subprocess.run(['python3', str(root / 'test-update-installer.py')], check=True)
    subprocess.run(['python3', str(root / 'test-mod-manager.py'), '--shared-only'], check=True)
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
for target in (TARGETS if args.minecraft == 'all' else (args.minecraft,)):
    print('Testing Minecraft',target,flush=True)
    subprocess.run(['python3', str(root / 'test-mod-manager.py'), '--client-only', '--minecraft', target], check=True)
    subprocess.run(['python3', str(root / 'test-emt-backend.py'), '--minecraft', target], check=True)
    subprocess.run(['python3', str(root / 'test-updater.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-update-history.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-building-material-work.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-building-sync.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-printer-material.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-delivery.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-building-ui.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-auto-resume.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-builder-control.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-map-art.py')], env={**os.environ, 'HUB_MC_TARGET':target}, check=True)
    subprocess.run(['python3', str(root / 'test-build-sim.py'), '--minecraft', target, '--scenario', 'all'], check=True)
    classes = root / 'build/test-classes' / target
    classes.mkdir(parents=True, exist_ok=True)
    compiled = compiled_target(target)
    classpath = str(compiled / 'classes') + ':' + (compiled / 'classpath.txt').read_text()
    sources = sorted((root / 'src/test/java').rglob('*.java'))
    sources.append(root / 'src/test/sim/dev/cloudflight/building/SimVanillaData.java')
    subprocess.run([str(java / 'javac'), '--release', '25', '-encoding', 'UTF-8', '-proc:none', '-cp', classpath, '-d', str(classes),
                    *production_sources(target), *sources], check=True)
    for test in (
        'FlightDataTest', 'FlightClientMessageTest', 'FlightChargeTest', 'FlightControlTest', 'FlightBoundsTest',
        'TeleportRequestsTest', 'RepairControllerTest', 'AdaptiveChargeTest', 'building.BuildCellLedgerTest',
        'building.BuildProtocolCapabilityTest', 'building.GhastEquipmentTest', 'building.BuildZoneGridTest', 'FastLandingTest', 'FlightSettingsTest', 'SpeedDiagnosticsTest', 'GhastBuildMachineTest', 'GhastRepairRouteTest', 'BuildWorkflowTest', 'GhastEmptyBoxesTest', 'GhastPackBatchTest', 'GhastWorkBatchTest', 'GhastDeferredRecoveryTest', 'GhastConstructionFrontierTest', 'GhastHorizontalRouteTest', 'GhastFlightClearanceTest',
        'WarehouseQuantityTest', 'WarehouseContainerTest', 'WarehouseResponseParserTest', 'ui.warehouse.PlayerIdSuggestionsTest', 'HubCloudTaskTest', 'HubCraftReplyTest', 'HubConstructionTest', 'AssistantRegistryTest', 'LayerRouteTest', 'building.LayerSweepTest', 'GhastFlightTest', 'GhastWorkStopTest', 'BuildCameraTest', 'GhastDeliveryWindowTest', 'GhastMaterialWindowTest', 'WarehouseVanillaTooltipTest', 'GhastBlockMatchTest', 'GhastLayerSupportTest', 'GhastPlacementTest', 'GhastBoxDeltaTest', 'GhastAttackGuardTest', 'GhastBuildJournalTest', 'GhastRecoveryTest', 'ReconnectPolicyTest', 'GhastQuoteTest', 'BuildProjectDataTest', 'BuildProjectHistoryTest', 'BuildMaterialPlanTest', 'BuildCheckCacheTest', 'BuildFeedbackTest', 'BuildInventorySpaceTest', 'BuildCloudArchiveTest',
        'BuildSharedProjectsTest', 'ui.warehouse.AreaDepositModalTest',
    ):
        result = subprocess.run([str(java / 'java'), '-Djava.awt.headless=true', '-cp', str(classes) + ':' + classpath, 'dev.cloudflight.' + test])
        if result.returncode:
            sys.exit(result.returncode)
