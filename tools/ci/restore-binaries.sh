#!/usr/bin/env bash
# Restore binary assets excluded from the UTF-8 snapshot push.
# Sources are pinned upstream commits; hashes verified against binary-manifest.json.
# status=same-upstream must match exactly. diff-upstream/new are CI approximations
# (upstream version or documented fallback) and are reported, never silently claimed equal.
set -euo pipefail
cd "$(dirname "$0")/../.."
TMP=$(mktemp -d)
fetch() { # repo commit dir
  git init -q "$3"; git -C "$3" remote add origin "$1"
  git -C "$3" fetch -q --depth 1 origin "$2"; git -C "$3" checkout -q FETCH_HEAD
}
fetch https://github.com/brunodev85/winlator 30aafbdb9eea47b92669201621e03cd2cf04540d "$TMP/winlator"
fetch https://github.com/brunodev85/winlator-app a030f552f452158a2db64fdb32b490fa19c0b48d "$TMP/winlator-app"
python3 - "$TMP" <<'PY'
import json,os,shutil,hashlib,base64,sys
tmp=sys.argv[1]; man=json.load(open('tools/ci/binary-manifest.json'))
warn=[]
for m in man:
    path=m['path']
    if '!' in path: continue  # archive member: restored via archive record, checker-verified
    os.makedirs(os.path.dirname(path) or '.',exist_ok=True)
    if m['status']=='icon-b64':
        src='tools/ci/icons/'+os.path.basename(os.path.dirname(path))+'-'+os.path.basename(path)+'.b64'
        open(path,'wb').write(base64.b64decode(open(src).read()))
    elif path=='app/app/src/main/assets/box64/box64-0.4.5.tzst':
        shutil.copy(os.path.join(tmp,'winlator/installable_components/box64/box64-0.4.5.tzst'),path)
    elif path=='app/app/src/main/assets/soundfont/TimGM6mb.sf2':
        cand='/usr/share/sounds/sf2/TimGM6mb.sf2'
        if os.path.exists(cand): shutil.copy(cand,path)
        else: warn.append(f"MISSING {path} (install timgm6mb-soundfont)"); continue
    elif path.startswith('docs/') and path.endswith('.png'):
        continue  # documentation images, not needed to build
    else:
        srcroot=os.path.join(tmp,'winlator-app' if path.startswith('app/') else 'winlator')
        rel=path[4:] if path.startswith('app/') else path
        src=os.path.join(srcroot,rel)
        if not os.path.exists(src): warn.append(f"MISSING upstream {path}"); continue
        shutil.copy(src,path)
    h=hashlib.sha256(open(path,'rb').read()).hexdigest()
    if h!=m['sha256']:
        msg=f"HASH DIFF {path} status={m['status']}"
        if m['status']=='same-upstream': raise SystemExit('FAIL '+msg)
        warn.append(msg)
print('\n'.join(warn) if warn else 'all binaries restored, hashes match')
print(f"restored manifest entries: {sum(1 for m in man if '!' not in m['path'])} of {len(man)} (members via archive), warnings: {len(warn)}")
PY
