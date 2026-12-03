#!/usr/bin/env python3
"""Exercise the actual Java 21-compatible updater transport against a bounded HTTPS fixture."""
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import ssl,subprocess,threading,time,sys
root=Path(__file__).resolve().parent;work=root/'build/update-http-test';work.mkdir(parents=True,exist_ok=True)
subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=localhost','-addext','subjectAltName=DNS:localhost','-keyout',str(work/'key.pem'),'-out',str(work/'cert.pem')],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
subprocess.run(['openssl','pkcs12','-export','-inkey',str(work/'key.pem'),'-in',str(work/'cert.pem'),'-out',str(work/'trust.p12'),'-passout','pass:fixture-only'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
class Handler(BaseHTTPRequestHandler):
 def log_message(self,*a):pass
 def do_GET(self):
  data=b'test' if self.path!='/large' else b'oversized'
  self.send_response(302 if self.path=='/redirect' else 503 if self.path=='/error' else 200)
  if self.path=='/redirect':self.send_header('Location','https://example.com/untrusted')
  self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.flush()
  if self.path=='/slow':time.sleep(2)
  try:self.wfile.write(data)
  except (BrokenPipeError,ConnectionResetError,ssl.SSLError):pass
server=ThreadingHTTPServer(('127.0.0.1',0),Handler);context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);context.load_cert_chain(work/'cert.pem',work/'key.pem');server.socket=context.wrap_socket(server.socket,server_side=True);threading.Thread(target=server.serve_forever,daemon=True).start()
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin';classes=work/'classes';classes.mkdir(exist_ok=True)
sources=[root/'src/main/java/dev/cloudflight'/p for p in ['HubUpdateTransport.java','BoundedBodyHandler.java']]+[root/'tests/UpdateTransportTest.java']
try:
 subprocess.run([str(java/'javac'),'--release','21','-d',str(classes),*map(str,sources)],check=True)
 subprocess.run([str(java/'java'),'-Djavax.net.ssl.trustStore='+str(work/'trust.p12'),'-Djavax.net.ssl.trustStorePassword=fixture-only','-cp',str(classes),'dev.cloudflight.UpdateTransportTest',f'https://localhost:{server.server_port}',*sys.argv[1:]],check=True)
finally:server.shutdown()
