"""Shared, additive metadata for performance reports (legacy baselines still readable)."""
import json
from pathlib import Path
import re


def host_metadata(path: Path):
    if not path.is_file():
        return {}
    fields = {}
    labels = {'Commit': 'commit', 'Runner image': 'runner_image', 'Architecture': 'architecture',
              'Model name': 'cpu_model', 'Vendor ID': 'cpu_vendor', 'CPU(s)': 'logical_cpus',
              'CPU family': 'cpu_family', 'Model': 'cpu_model_id', 'Stepping': 'cpu_stepping'}
    for line in path.read_text(encoding='utf-8', errors='replace').splitlines():
        key, sep, value = line.partition(':')
        if sep and key in labels and value.strip():
            fields[labels[key]] = value.strip()
        if re.match(r'^(?:openjdk|java) version ', line):
            fields['java'] = line.strip()
        if line.startswith('OpenJDK Runtime Environment') or line.startswith('Java(TM) SE Runtime Environment'):
            fields['java_runtime'] = line.strip()
    return fields


def android_metadata(outputs: Path):
    contexts = []
    for path in sorted(outputs.rglob('*benchmarkData.json')):
        try:
            context = json.loads(path.read_text(encoding='utf-8')).get('context')
        except (OSError, ValueError, AttributeError):
            continue  # main report validates the actual measurements
        if not isinstance(context, dict):
            continue
        build = context.get('build')
        if not isinstance(build, dict):
            build = {}
        version = build.get('version')
        if not isinstance(version, dict):
            version = {}
        values = {key: context.get(key) for key in ('cpuCoreCount', 'cpuLocked', 'cpuMaxFreqHz', 'memTotalBytes',
                   'sustainedPerformanceModeEnabled', 'artMainlineVersion', 'compilationMode')}
        values.update(fingerprint=build.get('fingerprint'), sdk=version.get('sdk'), model=build.get('model'))
        values = {k: v for k, v in values.items() if isinstance(v, (str, int, float, bool))}
        if values and values not in contexts:
            contexts.append(values)
    return contexts


def metadata(host_log: Path, outputs: Path | None = None):
    result = {'host': host_metadata(host_log)}
    if outputs is not None:
        result['android'] = android_metadata(outputs)
    return result


def comparison_note(current, previous):
    """Never infer identical hardware from a missing or legacy metadata section."""
    previous = previous if isinstance(previous, dict) else {}
    current = current if isinstance(current, dict) else {}
    if 'shards' in current or 'shards' in previous:
        old_shards, new_shards = previous.get('shards'), current.get('shards')
        if not isinstance(old_shards, dict) or not isinstance(new_shards, dict) or not old_shards or set(old_shards) != set(new_shards):
            return 'Environnement non vérifiable : comparaison d’une campagne multi-runners avec une référence différente ou incomplète.'
        notes = {group: comparison_note(new_shards[group], old_shards[group]) for group in sorted(new_shards)}
        return 'Comparaison par groupe (runners indépendants) : ' + ' ; '.join(f'{group}: {note}' for group, note in notes.items())
    old_host = previous.get('host') or {}
    new_host = current.get('host') or {}
    if not isinstance(old_host, dict) or not isinstance(new_host, dict):
        return 'Environnement non vérifiable : métadonnées invalides.'
    keys = ('cpu_model', 'cpu_vendor', 'logical_cpus', 'architecture', 'runner_image', 'java', 'java_runtime')
    changed = [key for key in keys if key in old_host and key in new_host and old_host[key] != new_host[key]]
    old_android, new_android = previous.get('android'), current.get('android')
    if old_android and new_android and old_android != new_android:
        changed.append('android')
    if changed:
        return 'Environnements différents : ' + ', '.join(changed) + '. Les écarts ne prouvent pas une régression du code.'
    if any(key not in old_host or key not in new_host for key in keys) or (
            'android' in current and (not old_android or not new_android)):
        return 'Environnement non vérifiable : métadonnées absentes ou partielles (référence historique possible).'
    return 'Métadonnées renseignées concordantes ; charge de l’hôte et fréquence réelle non garanties.'


def describe(meta):
    lines = ['### Environnement de mesure', '']
    if 'shards' in meta:
        lines += ['Campagne multi-runners : les comparaisons entre groupes ne supposent pas un matériel commun.', '']
        for group, shard in sorted(meta['shards'].items()):
            lines += [f'#### {group} — tentative {shard.get("attempt", "?")}', '']
            lines += describe(shard)[2:]
        if not meta['shards']:
            lines += ['Aucun groupe validé.', '']
        return lines
    host = meta.get('host', {})
    for key in ('commit', 'runner_image', 'cpu_model', 'cpu_vendor', 'logical_cpus', 'architecture', 'java', 'java_runtime'):
        value = host.get(key, 'non renseigné')
        lines.append(f'- {key}: {value}')
    for context in meta.get('android', []):
        for key, value in context.items():
            lines.append(f'- Android {key}: {value}')
    if 'android' in meta and not meta['android']:
        lines.append('- Android : contexte de benchmark non disponible')
    return lines + ['']
