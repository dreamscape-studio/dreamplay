#!/usr/bin/env python3
"""X11 symbol-superset gate: rebuilt exported symbols must cover shipped set,
SONAME must match; DT_NEEDED printed for review (difference = flag, not auto-fail).
Usage: symbol_gate.py SHIPPED_DIR BUILT_DIR | --self-test"""
import subprocess, sys, pathlib
PAIRS=[('libXext','libXext.so.6.4.0'),('libXrender','libXrender.so.1.3.0'),
 ('libXrandr','libXrandr.so.2.2.0'),('libXi','libXi.so.6.1.0'),
 ('libXfixes','libXfixes.so.3.1.0'),('libXcursor','libXcursor.so.1.0.2'),
 ('libXcomposite','libXcomposite.so.1.0.0'),('libXdmcp','libXdmcp.so.6.0.0'),
 ('libXau','libXau.so.6.0.0'),('libXxf86vm','libXxf86vm.so.1.0.0')]
def syms(p):
    out=subprocess.check_output(['nm','-D','--defined-only',str(p)],text=True)
    return {l.split()[-1].split('@')[0] for l in out.splitlines() if len(l.split())>=3}
def dyn(p,tag):
    out=subprocess.check_output(['readelf','-d',str(p)],text=True)
    return sorted(l.split('[')[-1].rstrip(']') for l in out.splitlines() if tag in l)
def missing(shipped,built): return shipped-built
def main():
    if sys.argv[1:]==['--self-test']:
        assert missing({'a','b'},{'a'})=={'b'}  # planted missing symbol must be caught
        assert missing({'a'},{'a','b'})==set()
        print('self-test OK (planted missing symbol detected)'); return 0
    shipped_dir,built_dir=map(pathlib.Path,sys.argv[1:3]); fail=0
    for name,shipped_name in PAIRS:
        shipped=shipped_dir/shipped_name
        cands=sorted(built_dir.glob(name+'.so.*.*'))
        if not shipped.is_file() or not cands:
            print(name,'MISSING shipped or built'); fail=1; continue
        built=cands[0]; miss=missing(syms(shipped),syms(built))
        soname_ok=dyn(shipped,'(SONAME)')==dyn(built,'(SONAME)')
        print(name,'shipped_syms',len(syms(shipped)),'built_syms',len(syms(built)),
              'missing',sorted(miss),'soname_ok',soname_ok,
              'needed_shipped',dyn(shipped,'(NEEDED)'),'needed_built',dyn(built,'(NEEDED)'))
        if miss or not soname_ok: fail=1
    return fail
if __name__=='__main__': sys.exit(main())
