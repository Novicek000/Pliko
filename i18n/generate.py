#!/usr/bin/env python3
"""Builds app/src/main/res/values*/strings.xml from i18n/<lang>.txt (key|text, plurals as key#quantity|text).
Run from the repository root: python3 i18n/generate.py i18n app/src/main/res
en.txt is the reference: every language must have the same keys and placeholders."""
import sys, re, os
from xml.sax.saxutils import escape
QUANT = {'en':{'one','other'},'pl':{'one','few','many','other'},'de':{'one','other'},'fr':{'one','many','other'},
 'es':{'one','many','other'},'it':{'one','many','other'},'pt':{'one','many','other'},'nl':{'one','other'},
 'uk':{'one','few','many','other'},'cs':{'one','few','many','other'},'tr':{'one','other'},'zh':{'other'},
 'ja':{'other'},'ko':{'other'},'hi':{'one','other'},'id':{'other'},'ar':{'zero','one','two','few','many','other'}}
def load(p):
    d={}
    for n,l in enumerate(open(p, encoding='utf-8').read().splitlines(),1):
        if not l.strip(): continue
        k,_,v=l.partition('|')
        if not _: sys.exit(f'{p}:{n}: no |')
        if k in d: sys.exit(f'{p}:{n}: dup {k}')
        d[k]=v
    return d
PH=re.compile(r'%(?:\d+\$)?[sd]')
def esc(v):
    v=re.sub(r"(?<!\\)'", r"\\'", v); v=re.sub(r'(?<!\\)"', r'\\"', v)
    v=escape(v)
    if v[:1] in '@?': v='\\'+v
    return v
def gen(ref, d, lang, out):
    errs=[]
    rk={k.split('#')[0] for k in ref}; dk={k.split('#')[0] for k in d}
    for k in rk-dk: errs.append('missing '+k)
    for k in dk-rk: errs.append('extra '+k)
    for k,v in d.items():
        base=k.split('#')[0]
        refv=ref.get(k) or ref.get(base+'#other') or ref.get(base)
        if refv is not None and '#' not in k and sorted(PH.findall(v))!=sorted(PH.findall(refv)): errs.append(f'placeholder {k}: {v}')
        if '#' in k:
            q=k.split('#')[1]
            if q not in QUANT[lang]: errs.append(f'bad quantity {k}')
            if PH.findall(v) and set(PH.findall(v))!=set(PH.findall(ref[base+'#other'])): errs.append(f'placeholder {k}')
    for b in {k.split('#')[0] for k in d if '#' in k}:
        if b+'#other' not in d: errs.append('no other '+b)
    if errs: print(lang, *errs, sep='\n  '); sys.exit(1)
    lines=['<?xml version="1.0" encoding="utf-8"?>','<!-- Generated from translations; edit the source table, not this file. -->','<resources>']
    if lang=='en': lines.append('    <string name="app_name" translatable="false">Pliko</string>')
    done=set()
    for k,v in d.items():
        if '#' not in k: lines.append(f'    <string name="{k}">{esc(v)}</string>')
        else:
            b=k.split('#')[0]
            if b in done: continue
            done.add(b)
            lines.append(f'    <plurals name="{b}">')
            for k2,v2 in d.items():
                if k2.split('#')[0]==b: lines.append(f'        <item quantity="{k2.split("#")[1]}">{esc(v2)}</item>')
            lines.append('    </plurals>')
    lines.append('</resources>')
    os.makedirs(os.path.dirname(out), exist_ok=True)
    open(out,'w',encoding='utf-8').write('\n'.join(lines)+'\n')
    print(lang, len(d), 'ok')
if __name__=='__main__':
    src, res = sys.argv[1], sys.argv[2]
    ref=load(os.path.join(src,'en.txt'))
    DIRS={'en':'values','zh':'values-zh-rCN','pt':'values-pt','id':'values-in'}
    for f in sorted(os.listdir(src)):
        if not f.endswith('.txt'): continue
        lang=f[:-4]
        gen(ref, load(os.path.join(src,f)), lang, os.path.join(res, DIRS.get(lang,'values-'+lang), 'strings.xml'))
