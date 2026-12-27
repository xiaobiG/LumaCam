#!/usr/bin/env python3
"""Offline smoke test for the Media3 RTSP/TCP client. Loopback, synthetic H.264 only."""
import base64
import itertools
import re
import sys
import socketserver
import struct
import subprocess
import time

mode = int(sys.argv[1]) if len(sys.argv) == 2 else 0
assert mode in (0, 1, 2, 3)
port = 18554 + mode
source = ['testsrc2=size=640x360:rate=12', 'testsrc=size=640x360:rate=12,format=yuv420p',
          'smptebars=size=640x360:rate=12', 'testsrc2=size=640x360:rate=12,hue=h=155'][mode]
raw = subprocess.check_output([
    'ffmpeg', '-loglevel', 'error', '-f', 'lavfi', '-i', source,
    '-frames:v', '24', '-c:v', 'libx264', '-tune', 'zerolatency', '-preset', 'ultrafast',
    '-x264-params', 'aud=1:keyint=12:repeat-headers=1:bframes=0', '-f', 'h264', '-'])
units = [n for n in re.split(b'\x00\x00\x00?\x01', raw) if n]
frames = []
for n in units:
    if n[0] & 31 == 9:
        frames.append([])
    if n[0] & 31 in (1, 5, 7, 8):
        frames[-1].append(n)
sps, pps = [next(u for u in units if u[0] & 31 == kind) for kind in (7, 8)]
config = ','.join(base64.b64encode(n).decode() for n in [sps, pps])
host = '10.0.2.2' if mode else '127.0.0.1'
url = f'rtsp://{host}:{port}/live'
sdp = ('v=0\r\no=- 0 0 IN IP4 127.0.0.1\r\ns=Local camera fixture\r\nt=0 0\r\n'
       'a=control:*\r\nm=video 0 RTP/AVP 96\r\nc=IN IP4 127.0.0.1\r\na=rtpmap:96 H264/90000\r\n'
       f'a=fmtp:96 packetization-mode=1;profile-level-id={sps[1:4].hex()};sprop-parameter-sets={config}\r\n'
       'a=control:trackID=0\r\n')


def packets(n):
    if len(n) < 1300:
        yield n
        return
    for off in range(1, len(n), 1200):
        flags = (128 if off == 1 else 0) | (64 if off + 1200 >= len(n) else 0)
        yield bytes([(n[0] & 224) | 28, flags | (n[0] & 31)]) + n[off:off+1200]


class Pattern(socketserver.StreamRequestHandler):
    def handle(self):
        self.request.settimeout(10)
        try:
            while True:
                line = self.rfile.readline(2048)
                if not line:
                    return
                method = line.split()[0]
                headers = {}
                for _ in range(48):
                    field = self.rfile.readline(4096).strip()
                    if not field:
                        break
                    key, value = field.split(b':', 1)
                    headers[key.lower()] = value.strip()
                extra, body = '', ''
                if method == b'OPTIONS':
                    extra = 'Public: OPTIONS, DESCRIBE, SETUP, PLAY, TEARDOWN\r\n'
                elif method == b'DESCRIBE':
                    extra, body = f'Content-Base: {url}/\r\nContent-Type: application/sdp\r\n', sdp
                elif method == b'SETUP':
                    extra = 'Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\nSession: LumaTest\r\n'
                elif method == b'PLAY':
                    extra = f'Session: LumaTest\r\nRange: npt=0.000-\r\nRTP-Info: url={url}/trackID=0;seq=1;rtptime=0\r\n'
                else:
                    return
                response = f"RTSP/1.0 200 OK\r\nCSeq: {int(headers[b'cseq'])}\r\n{extra}Content-Length: {len(body)}\r\n\r\n{body}"
                self.wfile.write(response.encode('ascii'))
                if method == b'PLAY':
                    break
            print('Streaming local test pattern', flush=True)
            seq = 1
            start = time.monotonic()
            for idx, frame in enumerate(itertools.cycle(frames)):
                if idx == 12 * 120:
                    return
                chunks = list(itertools.chain.from_iterable(packets(n) for n in frame))
                for i, payload in enumerate(chunks):
                    marker = 128 if i == len(chunks)-1 else 0
                    rtp = struct.pack('!BBHII', 128, 96 | marker, seq, idx * 7500, 1234) + payload
                    self.wfile.write(b'$\0' + struct.pack('!H', len(rtp)) + rtp)
                    seq = (seq + 1) % 65536
                time.sleep(max(0, start+(idx+1)/12-time.monotonic()))
        except (OSError, ValueError, KeyError, IndexError):
            return


if __name__ == '__main__':
    with socketserver.ThreadingTCPServer(('127.0.0.1', port), Pattern) as server:
        print('Loopback RTSP fixture ready', flush=True)
        server.daemon_threads = True
        server.serve_forever()
