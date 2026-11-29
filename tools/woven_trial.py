#!/usr/bin/env python3
"""The Plan 33 I3 trial's launcher edit (Proton). One run's edit of ProjectZomboid64.json, then restore.

  woven_trial.py prepare --run record          serve woven.jar, record an AOT cache from it
  woven_trial.py prepare --run use             serve woven.jar with that cache, log where every class came from
  woven_trial.py prepare --run record --control    the same without woven.jar (the comparison)
  woven_trial.py prepare --run use --control
  woven_trial.py restore                       put the launcher file back byte for byte
  woven_trial.py report                        how many of the saved classes the AOT cache supplied
  woven_trial.py selftest

For measured runs only (players get the same through aotCache). Every launch of a series uses wovenJar=true; the saving one needs no edit.
"""
import argparse, json, pathlib, re, shutil, sys, tempfile, zipfile

HOME = pathlib.Path.home()
GAME = HOME / '.steam/steam/steamapps/common/ProjectZomboid'
ZOMBOID = HOME / '.steam/steam/steamapps/compatdata/108600/pfx/drive_c/users/steamuser/Zomboid'
WIN_WOVEN = r'C:\users\steamuser\Zomboid\pzbutter\woven'
DROPPED = ('-Djava.class.path=', '-XX:AOTCache', '-XX:AOTMode', '-XX:AOTConfiguration', '-XX:+AOTClassLinking',
           '-XX:-AOTClassLinking', '-Xlog:aot', '-Xlog:class+load')
SIGNATURE = re.compile(r'^META-INF/[^/]+\.(SF|RSA|DSA|EC)$', re.I)


def edit(config, run, control):
    """The launcher JSON for one trial run: every classpath and AOT flag replaced by the trial's."""
    name = 'control' if control else 'woven'
    classpath = ([] if control else [WIN_WOVEN + r'\woven.jar']) + [WIN_WOVEN + r'\game-unsigned.jar']
    flags = ['-Djava.class.path=' + ';'.join(classpath), '-XX:-AOTClassLinking']
    if run == 'record':
        flags.append('-XX:AOTCacheOutput=%s\\%s.aot' % (WIN_WOVEN, name))
    else:
        flags += ['-XX:AOTCache=%s\\%s.aot' % (WIN_WOVEN, name), '-Xlog:class+load:file=%s\\classload-%s.log' % (WIN_WOVEN, name)]
    out = dict(config)
    out['vmArgs'] = [a for a in config['vmArgs'] if not a.startswith(DROPPED)] + flags
    return out


def unsigned_copy(game_jar, copy):
    """The game jar without its signature files: classes of a signed jar cannot share a package with ours, nor be cached."""
    if copy.exists() and copy.stat().st_mtime >= game_jar.stat().st_mtime:
        return
    part = copy.with_suffix('.part')
    with zipfile.ZipFile(game_jar) as src, zipfile.ZipFile(part, 'w', zipfile.ZIP_STORED) as dst:
        for item in src.infolist():
            if not SIGNATURE.match(item.filename):
                dst.writestr(item.filename, src.read(item))
    part.replace(copy)


def prepare(game, zomboid, run, control):
    launcher, woven = game / 'ProjectZomboid64.json', zomboid / 'pzbutter/woven'
    backup = launcher.with_name(launcher.name + '.woventrial')
    if backup.exists():
        sys.exit(f'{backup} exists: a trial run was not restored; run "restore" first')
    if not control and not (woven / 'woven.txt').is_file():
        sys.exit(f'no saved classes in {woven}: launch once with wovenJar=true first')
    cache = woven / ('control.aot' if control else 'woven.aot')
    if run == 'use' and not cache.is_file():
        sys.exit(f'{cache} is missing: do the "record" run first')
    woven.mkdir(parents=True, exist_ok=True)
    unsigned_copy(game / 'projectzomboid.jar', woven / 'game-unsigned.jar')
    if run == 'record':
        cache.unlink(missing_ok=True)
    else:
        (woven / ('classload-%s.log' % ('control' if control else 'woven'))).unlink(missing_ok=True)
    original = launcher.read_bytes()
    backup.write_bytes(original)
    launcher.write_text(json.dumps(edit(json.loads(original), run, control), indent='\t'))
    print(f'prepared: {run}{" (control)" if control else ""}. Run "restore" when the game has closed.')


def restore(game):
    launcher = game / 'ProjectZomboid64.json'
    backup = launcher.with_name(launcher.name + '.woventrial')
    if not backup.exists():
        sys.exit('nothing to restore')
    launcher.write_bytes(backup.read_bytes())
    backup.unlink()
    print('launcher restored')


def shared(log_text, classes):
    """Of these classes (internal names), how many were loaded and how many of those came from the AOT cache."""
    wanted = {c.replace('/', '.') for c in classes}
    loaded, cached = set(), set()
    for line in log_text.splitlines():
        m = re.search(r'\[class,load\] (\S+) source: (.*)$', line)
        if m and m.group(1) in wanted:
            loaded.add(m.group(1))
            if 'shared objects file' in m.group(2):
                cached.add(m.group(1))
    return len(loaded), len(cached)


def report(zomboid):
    woven = zomboid / 'pzbutter/woven'
    classes = [l.split('\t')[1] for l in (woven / 'woven.txt').read_text().splitlines() if l.startswith('class\t')]
    for name in ('woven', 'control'):
        log = woven / f'classload-{name}.log'
        if log.is_file():
            loaded, cached = shared(log.read_text(errors='replace'), classes)
            print(f'{name}: {cached} of {loaded} loaded came from the AOT cache ({len(classes)} saved)')


def selftest():
    before = {'mainClass': 'x', 'classpath': ['.', 'projectzomboid.jar'],
              'vmArgs': ['-Xmx8g', '-Djava.class.path=old', '-XX:-AOTClassLinking', '-Xlog:aot=info', '-XX:AOTCacheOutput=y.aot', '-Dkeep=1']}
    out = edit(before, 'record', False)
    assert out['vmArgs'][:2] == ['-Xmx8g', '-Dkeep=1'] and out['vmArgs'][2].split('=', 1)[1].split(';')[0].endswith('woven.jar'), out
    assert sum(a.startswith('-Djava.class.path=') for a in out['vmArgs']) == 1 and before['vmArgs'][1] == '-Djava.class.path=old'
    assert 'woven.jar' not in ''.join(edit(before, 'use', True)['vmArgs'])
    log = '[0.1s][info][class,load] zombie.A source: shared objects file\n[0.1s][info][class,load] zombie.B source: file:/x/woven.jar\n[0.1s][info][class,load] zombie.C source: shared objects file\n'
    assert shared(log, ['zombie/A', 'zombie/B', 'zombie/Z']) == (2, 1)
    with tempfile.TemporaryDirectory(dir=HOME / '.cache') as d:
        root = pathlib.Path(d)
        game, zom = root / 'game', root / 'zom'
        game.mkdir()
        (zom / 'pzbutter/woven').mkdir(parents=True)
        (zom / 'pzbutter/woven/woven.txt').write_text('class\tzombie/A\n')
        raw = json.dumps(before).encode() + b'\n\n'
        (game / 'ProjectZomboid64.json').write_bytes(raw)
        with zipfile.ZipFile(game / 'projectzomboid.jar', 'w') as z:
            z.writestr('META-INF/KEY.SF', 's')
            z.writestr('META-INF/MANIFEST.MF', 'm')
            z.writestr('zombie/A.class', b'a')
        prepare(game, zom, 'record', False)
        with zipfile.ZipFile(zom / 'pzbutter/woven/game-unsigned.jar') as z:
            assert sorted(z.namelist()) == ['META-INF/MANIFEST.MF', 'zombie/A.class']
        try:
            prepare(game, zom, 'record', False)
            raise AssertionError('a second prepare must be refused')
        except SystemExit:
            pass
        restore(game)
        assert (game / 'ProjectZomboid64.json').read_bytes() == raw, 'byte for byte'
    print('selftest passed')


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('command', choices=['prepare', 'restore', 'report', 'selftest'])
    ap.add_argument('--run', choices=['record', 'use'])
    ap.add_argument('--control', action='store_true')
    ap.add_argument('--game', type=pathlib.Path, default=GAME)
    ap.add_argument('--zomboid', type=pathlib.Path, default=ZOMBOID)
    a = ap.parse_args()
    if a.command == 'selftest':
        selftest()
    elif a.command == 'restore':
        restore(a.game)
    elif a.command == 'report':
        report(a.zomboid)
    else:
        if not a.run:
            ap.error('prepare needs --run')
        prepare(a.game, a.zomboid, a.run, a.control)


if __name__ == '__main__':
    main()
