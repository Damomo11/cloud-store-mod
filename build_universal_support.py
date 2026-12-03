"""Read-only build constants shared with validation, without executing the build CLI."""
import importlib.util
from pathlib import Path
_spec=importlib.util.spec_from_file_location('hub_universal_build',Path(__file__).with_name('build-universal.py'))
_module=importlib.util.module_from_spec(_spec);_spec.loader.exec_module(_module)
ROOT,WORK,TARGETS,JAVA,CONFIG=(_module.ROOT,_module.WORK,_module.TARGETS,_module.JAVA,_module.CONFIG)
