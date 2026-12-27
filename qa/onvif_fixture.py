#!/usr/bin/env python3
"""Synthetic ONVIF Media v1 HTTP device at the Android emulator's host-loopback alias."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import xml.etree.ElementTree as ET

MEDIA = 'http://www.onvif.org/ver10/media/wsdl'
DEVICE = 'http://www.onvif.org/ver10/device/wsdl'
PROFILES = {'hall': ('Gallery', 18555), 'foyer': ('Entrance', 18556), 'deck': ('Terrace', 18557)}


class Camera(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        try:
            length = int(self.headers['Content-Length'])
            assert 0 < length < 8192
            body = ET.fromstring(self.rfile.read(length)).find('{*}Body')
            job = body[0]
            method = job.tag.split('}')[-1]
            assert self.headers['SOAPAction'].endswith('/' + method + '"')
            if method == 'GetCapabilities':
                assert self.path == '/onvif/device_service'
                data = ('<tds:GetCapabilitiesResponse><tds:Capabilities><tt:Media>'
                        '<tt:XAddr>http://10.0.2.2:18880/onvif/media</tt:XAddr>'
                        '</tt:Media></tds:Capabilities></tds:GetCapabilitiesResponse>')
            elif method == 'GetProfiles':
                assert self.path == '/onvif/media'
                fields = ''.join(
                    f'<trt:Profiles token="{key}"><tt:Name>{value[0]}</tt:Name>'
                    '<tt:VideoEncoderConfiguration><tt:Encoding>H264</tt:Encoding>'
                    '<tt:Resolution><tt:Width>640</tt:Width><tt:Height>360</tt:Height></tt:Resolution>'
                    '</tt:VideoEncoderConfiguration></trt:Profiles>' for key, value in PROFILES.items())
                data = '<trt:GetProfilesResponse>' + fields + '</trt:GetProfilesResponse>'
            else:
                assert self.path == '/onvif/media' and method == 'GetStreamUri'
                assert job.find('.//{*}Protocol').text == 'RTSP'
                token = job.find('{*}ProfileToken').text
                port = PROFILES[token][1]
                data = ('<trt:GetStreamUriResponse><trt:MediaUri>'
                        f'<tt:Uri>rtsp://10.0.2.2:{port}/live</tt:Uri>'
                        '</trt:MediaUri></trt:GetStreamUriResponse>')
            message = ('<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" '
                       f'xmlns:trt="{MEDIA}" xmlns:tds="{DEVICE}" xmlns:tt="http://www.onvif.org/ver10/schema">'
                       '<s:Body>' + data + '</s:Body></s:Envelope>').encode()
        except Exception:
            self.send_error(400)
            return
        print('OK', method, flush=True)
        self.send_response(200)
        self.send_header('Content-Type', 'application/soap+xml')
        if method == 'GetProfiles':
            self.send_header('Transfer-Encoding', 'chunked')
            self.end_headers()
            for i in range(0, len(message), 128):
                chunk = message[i:i+128]
                self.wfile.write(('%x\r\n' % len(chunk)).encode() + chunk + b'\r\n')
            self.wfile.write(b'0\r\n\r\n')
        else:
            self.send_header('Content-Length', str(len(message)))
            self.end_headers()
            self.wfile.write(message)


if __name__ == '__main__':
    with ThreadingHTTPServer(('127.0.0.1', 18880), Camera) as server:
        print('Loopback ONVIF fixture ready', flush=True)
        server.serve_forever()
