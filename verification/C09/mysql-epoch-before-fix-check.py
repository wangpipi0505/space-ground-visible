import json,urllib.request
u=urllib.request.build_opener(urllib.request.ProxyHandler({}))
with u.open("http://127.0.0.1:18090/api/v1/space/catalog/items/satellites/C08-SAT") as r:x=json.load(r)
expected="2026-07-01T10:00:00Z"
print("fileEpoch="+expected+";storedApiEpoch="+x["epochTime"],flush=True)
assert x["epochTime"]==expected,"真实MySQL UTC历元未无损往返"
