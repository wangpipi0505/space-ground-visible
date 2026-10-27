"""本轮标准库验收网关：仅loopback静态页与/api代理，非生产Nginx实测声明。"""
from http.server import ThreadingHTTPServer,SimpleHTTPRequestHandler
from pathlib import Path
import http.client,sys,json
root=Path(sys.argv[1]).resolve()
class Handler(SimpleHTTPRequestHandler):
 def __init__(self,*a,**kw):super().__init__(*a,directory=str(root),**kw)
 def dispatch(self):
  if not self.path.startswith('/api/'):
   if self.command=='GET':return super().do_GET()
   self.send_error(405);return
  body=self.rfile.read(int(self.headers.get('Content-Length',0)))
  headers={k:v for k,v in self.headers.items() if k.lower() not in ('host','connection','content-length')}
  conn=http.client.HTTPConnection('127.0.0.1',18088,timeout=180);conn.request(self.command,self.path,body=body,headers=headers);response=conn.getresponse();data=response.read();self.send_response(response.status)
  for k,v in response.getheaders():
   if k.lower() not in ('transfer-encoding','connection','content-length'):self.send_header(k,v)
  self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data);conn.close()
 do_GET=dispatch;do_POST=dispatch;do_PUT=dispatch;do_DELETE=dispatch;do_OPTIONS=dispatch
ThreadingHTTPServer(('127.0.0.1',5188),Handler).serve_forever()
