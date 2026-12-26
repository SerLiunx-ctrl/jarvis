import type { ApiEndpoint } from './apiDocumentation'

export type Language = 'cURL' | 'Python' | 'Node.js'
export interface Sample {
  method: ApiEndpoint['method']
  path: string
  json?: string
  fields?: Record<string,string>
  fileName?: string
  batchFiles?: string[]
  idempotencyKey?: string
}

// 参数只能成为代码中的字符串字面量，凭据始终由调用者的运行环境提供。
const shell = (value:string) => "'" + value.replaceAll("'", "'\\''") + "'"
const quote = (value:string) => JSON.stringify(value)

function curl(req:Sample) {
  const lines = [
    `curl -X ${req.method} "$JARVIS_BASE_URL"${shell(req.path)}`,
    '  -H "X-App-Id: $JARVIS_APP_ID"',
    '  -H "X-App-Key: $JARVIS_APP_KEY"',
  ]
  if(req.idempotencyKey) lines.push('  -H '+shell('Idempotency-Key: '+req.idempotencyKey))
  if(req.json) lines.push("  -H 'Content-Type: application/json'",'  --data-raw '+shell(req.json))
  if(req.fields) {
    for (const [name,value] of Object.entries(req.fields)) lines.push('  --form-string '+shell(name+'='+value))
    for (const name of req.batchFiles?.length?req.batchFiles:[req.fileName||'sample.txt']) {
      const file=name.replaceAll('\\','\\\\').replaceAll('"','\\"')
      lines.push('  -F '+shell((req.batchFiles?'files':'file')+'=@"./'+file+'"'))
    }
  }
  return lines.join(' \\\n')
}

function python(req:Sample) {
  const lines = ['import os', 'import requests', '', 'env = os.environ',
    'url = env["JARVIS_BASE_URL"].rstrip("/") + '+quote(req.path),
    'headers = {"X-App-Id": env["JARVIS_APP_ID"], "X-App-Key": env["JARVIS_APP_KEY"]}']
  if(req.idempotencyKey) lines.push('headers["Idempotency-Key"] = '+quote(req.idempotencyKey))
  const call=`requests.request("${req.method}", url, headers=headers, allow_redirects=False, timeout=60`
  if(req.json) {
    lines.push('headers["Content-Type"] = "application/json"', 'body = '+quote(req.json)+'.encode("utf-8")',
      'response = '+call+', data=body)')
  } else if(req.fields) {
    if (req.batchFiles) {
      lines.push('from contextlib import ExitStack','data = '+JSON.stringify(req.fields),
        'paths = '+JSON.stringify(req.batchFiles.length?req.batchFiles:['sample.txt']),
        'with ExitStack() as stack:',
        '    files = [("files", stack.enter_context(open(name, "rb"))) for name in paths]',
        '    response = '+call+', data=data, files=files)')
    } else lines.push('data = '+JSON.stringify(req.fields),'with open('+quote(req.fileName||'sample.txt')+', "rb") as source:',
      '    response = '+call+', data=data, files={"file": source})')
  } else lines.push('response = '+call+')')
  lines.push('print(response.status_code, response.json())')
  return lines.join('\n')
}

function node(req:Sample) {
  const lines = ['const env = process.env',
    'const url = env.JARVIS_BASE_URL.replace(/\\/+$/, "") + '+quote(req.path),
    'const headers = { "X-App-Id": env.JARVIS_APP_ID, "X-App-Key": env.JARVIS_APP_KEY }']
  if(req.idempotencyKey) lines.push('headers["Idempotency-Key"] = '+quote(req.idempotencyKey))
  if(req.json) lines.push('headers["Content-Type"] = "application/json"', 'const body = '+quote(req.json))
  if(req.fields) {
    const file=quote(req.fileName||'sample.txt')
    lines.unshift('import { openAsBlob } from "node:fs"','')
    lines.push('const body = new FormData()')
    for (const [name,value] of Object.entries(req.fields)) lines.push('body.set('+quote(name)+', '+quote(value)+')')
    if (req.batchFiles) {
      for(const name of req.batchFiles.length ? req.batchFiles : ['sample.txt']) {
        lines.push('body.append("files", await openAsBlob('+quote(name)+'), '+quote(name)+')')
      }
    } else lines.push('body.set("file", await openAsBlob('+file+'), '+file+')')
  }
  lines.push(`const res = await fetch(url, { method: "${req.method}", headers, ${req.json||req.fields?'body, ':''}redirect: "error", signal: AbortSignal.timeout(60000) })`,
    'console.log(res.status, await res.json())')
  return lines.join('\n')
}

export function example(req:Sample, language:Language) {
  if(language==='cURL') return curl(req)
  if(language==='Python') return python(req)
  return node(req)
}
