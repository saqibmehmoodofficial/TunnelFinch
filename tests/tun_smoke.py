import ctypes as c, socket as s, struct as st, threading,time,textwrap,pathlib
lib=c.CDLL('jni/bin/libhev-socks5-tunnel.so')
a,b=s.socketpair(type=s.SOCK_DGRAM)
a.setblocking(False)
b.settimeout(3)
server=s.socket()
server.bind(('127.0.0.1',0));server.listen(1);server.settimeout(2)
service=pathlib.Path('../../app/src/main/java/org/tunnelfinch/android/TunnelService.kt').read_text()
config=textwrap.dedent(service.split('config.writeText("""')[1].split('"""')[0]).replace('${bridge.port}',str(server.getsockname()[1])).replace('${bridge.secret}','test').encode()
def run():
    print('native exited with',lib.hev_socks5_tunnel_main_from_str(config,len(config),a.fileno()))
thread=threading.Thread(target=run,daemon=True)
thread.start()
def checksum(buf):
    if len(buf)%2:buf+=b'\0'
    n=sum(st.unpack('!%dH'%(len(buf)//2),buf))
    while n>65535:n=(n&65535)+(n>>16)
    return (~n)&65535
src=s.inet_aton('198.18.0.1')
def packet(dst,proto,body):
    head=st.pack('!BBHHHBBH4s4s',69,0,20+len(body),55,0,64,proto,0,src,dst)
    b.send(head[:10]+st.pack('!H',checksum(head))+head[12:]+body)
time.sleep(.25)
try:
    dns=st.pack('!6H',11,256,1,0,0,0)+b'\x07example\x03org\0\0\1\0\1'
    packet(s.inet_aton('198.18.0.2'),17,st.pack('!4H',50010,53,len(dns)+8,0)+dns)
    response=b.recv(1800)
    dst=response[-4:]
    print('mapped DNS address',s.inet_ntoa(dst))
    assert dst[0]==100
    def tcp(flags,seq,ack):
        tcp=st.pack('!HHIIBBHHH',34567,443,seq,ack,80,flags,16384,0,0)
        cs=checksum(src+dst+st.pack('!HH',6,len(tcp))+tcp)
        packet(dst,6,tcp[:16]+st.pack('!H',cs)+tcp[18:])
    tcp(2,1,0)
    synack=b.recv(1800)
    assert synack[33]&18==18
    tcp(16,2,st.unpack('!I',synack[24:28])[0]+1)
    conn,_=server.accept()
    conn.settimeout(2)
    assert conn.recv(3)==bytes([5,1,2])
    conn.sendall(bytes([5,2]))
    assert conn.recv(12)==b'\x01\x05finch\x04test'
    conn.sendall(bytes([1,0]))
    target=conn.recv(300)
    print('SOCKS5 CONNECT',target)
    assert target==bytes([5,1,0,3,11])+b'example.org\x01\xbb'
    conn.sendall(bytes([5,0,0,1,0,0,0,0,0,0])+b'ok')
    received=b.recv(1800)
    assert received.endswith(b'ok')
    print('TUN TCP delivery OK')
finally:
    lib.hev_socks5_tunnel_quit()
    thread.join(2)
    assert not thread.is_alive(), 'native stop hung with a live TCP stream'
# Reconnect immediately with a fresh TUN. Stop again while completely idle.
conn.close()
a.close()
b.close()
for i in range(4):
    a,b=s.socketpair(type=s.SOCK_DGRAM)
    a.setblocking(False)
    thread=threading.Thread(target=run,daemon=True)
    thread.start()
    time.sleep(.2)
    assert thread.is_alive(), 'failed to restart engine'
    lib.hev_socks5_tunnel_quit()
    thread.join(2)
    assert not thread.is_alive(), 'native stop hung when idle'
    a.close()
    b.close()
print('Idle shutdown and restart OK')

# The native authenticated stream carries real DNS requests when mapping is disabled,
# as well as ordinary UDP packets. Test both directions with the actual Hev engine.
config = config.split(b'mapdns:')[0]+b'misc:'+config.split(b'misc:')[1]
a,b=s.socketpair(type=s.SOCK_DGRAM)
a.setblocking(False)
b.settimeout(3)
thread=threading.Thread(target=run,daemon=True)
thread.start()
time.sleep(.25)
try:
    for ip,port,payload in [('198.18.0.2',53,dns),('192.0.2.15',443,b'hello')]:
        dst=s.inet_aton(ip)
        packet(dst,17,st.pack('!4H',50010+port,port,len(payload)+8,0)+payload)
        conn,_=server.accept()
        with conn:
            conn.settimeout(2)
            def read(size):
                result=conn.recv(size,s.MSG_WAITALL)
                assert len(result)==size
                return result
            assert read(3)==bytes([5,1,2])
            conn.sendall(bytes([5,2]))
            assert read(12)==b'\x01\x05finch\x04test'
            conn.sendall(bytes([1,0]))
            assert read(10)==bytes([5,5,0,1,0,0,0,0,0,0])
            conn.sendall(bytes([5,0,0,1,0,0,0,0,0,0]))
            n,h=st.unpack('!HB',read(3))
            addr=read(h-3)
            assert addr==bytes([1])+dst+st.pack('!H',port),addr
            assert read(n)==payload
            reply=b'response'
            conn.sendall(st.pack('!HB',len(reply),h)+addr+reply)
            response=b.recv(1800)
            assert response.endswith(reply) and response[12:16]==dst
            print('TUN UDP delivery OK',ip,port)
finally:
    lib.hev_socks5_tunnel_quit()
    thread.join(2)
    assert not thread.is_alive()
    a.close()
    b.close()
    server.close()
