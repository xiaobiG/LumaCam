#!/usr/bin/env python3
"""Consume the active Android emulator's temporary RTSP session through a loopback-only adb relay.
Never log the UI tree, credentials, wire headers or the source video.
"""
import base64
import concurrent.futures
import json
import os
import re
import socket
import struct
import subprocess
import time
import xml.etree.ElementTree as ET

def panel():
    serial=os.environ['LUMA_EMULATOR']
    assert re.fullmatch('emulator-[0-9]+',serial)
    for _ in range(6):
        text=subprocess.check_output(['adb','-s',serial,'exec-out','uiautomator','dump','/dev/tty'],timeout=40)
        if b'</hierarchy>' not in text: continue
        root=ET.fromstring(text[text.index(b'<?xml'):text.index(b'</hierarchy>')+12])
        items=[el.get('text','') for el in root.iter('node') if el.get('package')=='dev.lumacam.app']
        url=next((s for s in items if re.fullmatch(r'rtsp://10\.0\.2\.\d+:8554/live',s)),None)
        code=next((s for s in items if re.fullmatch(r'[a-zA-Z0-9_-]{16}',s)),None)
        if url and code and any('H.264' in s for s in items):
            return url,base64.b64encode(('viewer:'+code).encode()).decode()
        time.sleep(.5)
    raise RuntimeError("Open the RTSP session panel and wait for H.264")

def read_exact(stream,n):
    data=stream.read(n)
    if len(data)!=n:raise EOFError('short input')
    return data

def probe(url,auth,slow=False):
    with socket.create_connection(('127.0.0.1',int(os.environ['LUMA_RELAY'])),timeout=12) as s:
        with s.makefile('rb') as inp:
            seq=0
            def packet():
                ch,size=struct.unpack('!BH',read_exact(inp,3))
                return ch,read_exact(inp,size)
            def control(method,extra='',expected=200,send_auth=True,path=url):
                nonlocal seq
                seq+=1
                headers=('Authorization: Basic '+auth+'\r\n') if send_auth else ''
                data=f'{method} {path} RTSP/1.0\r\nCSeq: {seq}\r\n{headers}{extra}\r\n'
                s.sendall(data.encode())
                while (lead:=read_exact(inp,1))==b'$':packet()
                status=int((lead+inp.readline()).split()[1])
                assert status==expected, (method,status)
                fields={}
                while (row:=inp.readline().strip()):
                    k,v=row.split(b':',1)
                    fields[k.lower()]=v.strip()
                assert int(fields[b'cseq'])==seq
                body=read_exact(inp,int(fields.get(b'content-length',b'0')))
                return fields,body
            control('OPTIONS',send_auth=False)
            control('DESCRIBE',expected=401,send_auth=False)
            _,sdp=control('DESCRIBE')
            assert b'H264/90000' in sdp and b'sprop-parameter-sets' in sdp
            fields,_=control('SETUP','Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n',path=url+'/trackID=0')
            sid=fields[b'session'].decode().split(';')[0]
            extra=f'Session: {sid}\r\n'
            control('PLAY',extra)
            if slow: time.sleep(1.2)
            data=bytearray();last=None;frames=0;fragments=0;reports=0
            while frames<10:
                assert read_exact(inp,1)==b'$'
                ch,p=packet()
                if ch==1:
                    assert p[1]==200
                    reports+=1
                    continue
                assert ch==0 and p[1]&127==96
                sn=struct.unpack_from('!H',p,2)[0]
                if last is not None:assert sn==(last+1)&65535
                last=sn
                body=p[12:]
                if body[0]&31==28:
                    if body[1]&128:
                        data+=b'\0\0\0\1'+bytes([(body[0]&224)|(body[1]&31)])
                    data+=body[2:]
                    fragments+=1
                else:data+=b'\0\0\0\1'+body
                if p[1]&128:frames+=1
            control('GET_PARAMETER',extra)
            control('PAUSE',extra)
            control('PLAY',extra)
            assert read_exact(inp,1)==b'$'
            channel,_=packet()
            assert channel==0
            control('TEARDOWN',extra)
    result=json.loads(subprocess.run(['ffprobe','-v','error','-f','h264','-count_frames',
        '-show_entries','stream=codec_name,width,height,nb_read_frames','-of','json','pipe:0'],
        input=data,stdout=subprocess.PIPE,stderr=subprocess.PIPE,check=True).stdout)
    track=result['streams'][0]
    assert int(track['nb_read_frames'])>=9 and track['codec_name']=='h264'
    return dict(track=track,fragments=fragments,reports=reports,unauthorized=401,pause_resume=True)
def ffprobe_session(auth):
    # Keep the one-time local login out of the process arguments and diagnostics.
    userinfo=base64.b64decode(auth).decode()
    relay=int(os.environ['LUMA_RELAY'])
    stream=f'ffconcat version 1.0\nfile rtsp://{userinfo}@127.0.0.1:{relay}/live\noption rtsp_transport tcp\n'
    run=subprocess.run(['ffprobe','-loglevel','error','-protocol_whitelist','pipe,file,rtsp,tcp,rtp',
        '-f','concat','-safe','0','-read_intervals','%+#16','-count_frames',
        '-show_entries','stream=codec_name,width,height,nb_read_frames','-of','json','pipe:0'],
        input=stream.encode(),capture_output=True,timeout=50)
    if run.returncode:raise RuntimeError('FFprobe RTSP session failed')
    track=json.loads(run.stdout)['streams'][0]
    assert track['codec_name']=='h264' and int(track['nb_read_frames'])>=10
    return track

if __name__=='__main__':
    endpoint,authorization=panel()
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        jobs=[pool.submit(probe,endpoint,authorization,slow) for slow in (False,True)]
        clients=[j.result() for j in jobs]
    print(json.dumps(dict(clients=clients,ffprobe=ffprobe_session(authorization)),indent=2))
