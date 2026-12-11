from pathlib import Path

ROOT = Path(__file__).resolve().parent
TARGETS = ('26.3', '26.1.2', '26.2')


def compiled_target(game):
    return ROOT / {'26.3': 'build', '26.1.2': 'build/26.1.2', '26.2': 'build/universal/native/26.2'}[game]


def production_sources(game):
    sources = {}
    versions = ('26.1.2', game) if game == '26.2' else (game,)
    for folder in (ROOT / 'src/main/java', *(ROOT / 'src/versions' / version / 'java' for version in versions)):
        sources.update((path.relative_to(folder), path) for path in folder.rglob('*.java'))
    return sorted(sources.values())
