#!/usr/bin/env python3
import json, sys, os, urllib.request, re

BASE_URL = os.environ.get('NARAYA_BASE_URL', 'https://router.naraya.ai/v1')
API_KEY = os.environ.get('NARAYA_API_KEY', '')

def edn_str(s):
    s = s.replace('\\', '\\\\').replace('"', '\\"').replace('\n', '\\n')
    return f'"{s}"'

def to_edn(val):
    if val is None: return 'nil'
    if isinstance(val, bool): return str(val).lower()
    if isinstance(val, (int, float)): return str(val)
    if isinstance(val, str): return edn_str(val)
    if isinstance(val, list):
        return '(' + ','.join(to_edn(v) for v in val) + ')'
    if isinstance(val, dict):
        items = []
        for k, v in val.items():
            if isinstance(k, str) and re.match(r'^[a-zA-Z][a-zA-Z0-9_-]*$', k):
                items.append(f':{k} {to_edn(v)}')
            else:
                items.append(f'{to_edn(k)} {to_edn(v)}')
        return '{' + ','.join(items) + '}'
    return edn_str(str(val))

def main():
    body = sys.stdin.read()
    url = f'{BASE_URL}/chat/completions'
    hdr = {'Authorization': f'Bearer {API_KEY}', 'Content-Type': 'application/json'}
    try:
        r = urllib.request.Request(url, data=body.encode(), headers=hdr, method='POST')
        resp = json.loads(urllib.request.urlopen(r, timeout=60).read().decode())
        msg = resp['choices'][0]['message']
        content = msg.get('content')
        tool_calls = msg.get('tool_calls')
        if tool_calls:
            tc_list = []
            for tc in tool_calls:
                fn = tc['function']
                tc_list.append({
                    'id': tc['id'],
                    'name': fn['name'],
                    'arguments': json.loads(fn['arguments'])
                })
            print('{:tool-calls ' + to_edn(tc_list) + '}')
        else:
            print('{:content ' + (edn_str(content) if content else 'nil') + '}')
    except Exception as e:
        print('{:error ' + edn_str(str(e)) + '}')

if __name__ == '__main__':
    main()
