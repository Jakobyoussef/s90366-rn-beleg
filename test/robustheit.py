#!/usr/bin/env python3
"""Robustheitstest: schickt dem Server absichtlich fehlerhafte Pakete
(korrupte Header, falsche CRC, fremde Session, falsche Sequenznummern) und
prueft, ob die Reaktion zum Zustandsautomaten passt.
Danach wird der Client gegen einen Fake-Server getestet, der falsche ACKs sendet.

Aufruf: python3 robustheit.py <pfad/zu/filetransfer>
"""
import os, socket, struct, subprocess, sys, tempfile, time, threading

FT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else '../filetransfer')
ENV = dict(os.environ, JAVA_TOOL_OPTIONS='', _JAVA_OPTIONS='')

def _table():
    t = []
    for i in range(256):
        c = i
        for _ in range(8):
            c = (c >> 1) ^ 0x82F63B78 if c & 1 else c >> 1
        t.append(c)
    return t
T = _table()
def crc32c(data):
    c = 0xFFFFFFFF
    for b in data:
        c = T[(c ^ b) & 0xFF] ^ (c >> 8)
    return c ^ 0xFFFFFFFF
assert crc32c(b'123456789') == 0xE3069283

def start_payload(name, length, corrupt=False):
    n = name.encode()
    body = b'Start' + struct.pack('>QH', length, len(n)) + n
    c = crc32c(body) ^ (1 if corrupt else 0)
    return body + struct.pack('>I', c)

results = []
def check(desc, cond, detail=''):
    results.append(cond)
    print(('OK    ' if cond else 'FEHLER') + ' ' + desc + (' -> ' + detail if detail else ''))

def recv(s, t=0.5):
    s.settimeout(t)
    try:
        return s.recv(2048)
    except socket.timeout:
        return None

def ack_str(a):
    if a is None:
        return 'kein ACK'
    sid, nr, win = struct.unpack('>HBB', a[:4])
    r = f'session={sid} ack={nr} fenster={win}'
    if len(a) >= 8:
        r += ' crc=0x%08x' % struct.unpack('>I', a[4:8])
    return r

def test_server(port=45000):
    d = tempfile.mkdtemp()
    srv = subprocess.Popen([FT, 'server', str(port)], cwd=d, env=ENV,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(0.8)
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    dst = ('127.0.0.1', port)
    sid = 0x1234
    data = bytes(range(5))
    try:
        s.sendto(struct.pack('>HB', sid, 0) + start_payload('test.bin', 5, corrupt=True), dst)
        check('Startpaket mit falscher CRC wird ignoriert', recv(s) is None)
        bad = bytearray(struct.pack('>HB', sid, 0) + start_payload('test.bin', 5)); bad[3:8] = b'Stopp'
        s.sendto(bytes(bad), dst)
        check('Startpaket ohne Kennung "Start" wird ignoriert', recv(s) is None)
        s.sendto(struct.pack('>HB', sid, 1) + start_payload('test.bin', 5), dst)
        check('Startpaket mit Paketnr 1 wird ignoriert', recv(s) is None)
        s.sendto(b'\x12', dst)
        check('Zu kurzes Paket (1 Byte) wird ignoriert', recv(s) is None)
        s.sendto(struct.pack('>HB', sid, 0) + start_payload('test.bin', 5), dst)
        a = recv(s)
        check('Gueltiges Startpaket wird mit ACK 0 bestaetigt', a is not None and a[:3] == struct.pack('>HB', sid, 0), ack_str(a))
        s.sendto(struct.pack('>HB', sid, 0) + start_payload('test.bin', 5), dst)
        a = recv(s)
        check('Wiederholtes Startpaket -> erneut ACK 0', a is not None and a[2] == 0, ack_str(a))
        s.sendto(struct.pack('>HB', 0x9999, 1) + data, dst)
        check('Datenpaket mit fremder Session wird ignoriert', recv(s) is None)
        s.sendto(struct.pack('>HB', sid, 7) + data, dst)
        a = recv(s)
        check('Falsche Sequenznummer 7 -> letztes ACK (0) wiederholt', a is not None and a[2] == 0, ack_str(a))
        s.sendto(struct.pack('>HB', sid, 1), dst)
        a = recv(s)
        check('Datenpaket ohne Nutzdaten -> letztes ACK (0) wiederholt', a is not None and a[2] == 0, ack_str(a))
        s.sendto(struct.pack('>HB', sid, 1) + data, dst)
        a = recv(s)
        check('Datenpaket 1 -> ACK 1', a is not None and a[2] == 1, ack_str(a))
        s.sendto(struct.pack('>HB', sid, 1) + data, dst)
        a = recv(s)
        check('Duplikat Datenpaket 1 -> ACK 1 (Datei nicht doppelt)', a is not None and a[2] == 1, ack_str(a))
        crc = crc32c(data)
        s.sendto(struct.pack('>HBI', sid, 2, crc), dst)
        a = recv(s)
        ok = a is not None and len(a) == 8 and a[2] == 2 and struct.unpack('>I', a[4:8])[0] == crc
        check('CRC-Paket -> letztes ACK 2 mit Server-CRC (Big Endian)', ok, ack_str(a))
        s.sendto(struct.pack('>HBI', sid, 2, crc), dst)
        a = recv(s)
        check('Wiederholtes CRC-Paket (letztes ACK verloren) -> letztes ACK erneut', a is not None and len(a) == 8, ack_str(a))
        time.sleep(0.3)
        with open(os.path.join(d, 'test.bin'), 'rb') as f:
            check('Gespeicherte Datei ist korrekt (5 Byte 0..4)', f.read() == data)
        # zweite Uebertragung mit gleichem Namen -> test1.bin
        sid2 = 0x4321
        s.sendto(struct.pack('>HB', sid2, 0) + start_payload('test.bin', 0), dst)
        a = recv(s)
        s.sendto(struct.pack('>HBI', sid2, 1, crc32c(b'')), dst)
        a = recv(s)
        time.sleep(0.3)
        check('Leere Datei + Namenskonflikt -> test1.bin angelegt', os.path.exists(os.path.join(d, 'test1.bin')), ack_str(a))
    finally:
        srv.kill()

def test_client(port=45100):
    """Fake-Server: sendet zuerst falsche ACKs (fremde Session, falsche Nummer),
    verliert das erste Datenpaket und prueft, ob der Client korrekt wiederholt."""
    d = tempfile.mkdtemp()
    src = os.path.join(d, 'c.bin')
    payload = os.urandom(3000)
    open(src, 'wb').write(payload)
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.bind(('127.0.0.1', port))
    s.settimeout(5)
    log = []
    def server():
        got = b''
        expected = 1
        dropped = False
        try:
            while True:
                p, addr = s.recvfrom(2048)
                sid, nr = struct.unpack('>HB', p[:3])
                if nr == 0 and p[3:8] == b'Start':
                    s.sendto(struct.pack('>HBB', (sid + 1) & 0xFFFF, 0, 1), addr)   # fremde Session
                    s.sendto(struct.pack('>HBB', sid, 5, 1), addr)                   # falsche Nummer
                    s.sendto(struct.pack('>HBB', sid, 0, 1), addr)
                    log.append('start')
                    continue
                if nr == 1 and not dropped:
                    dropped = True
                    log.append('drop1')
                    continue
                if nr == expected and len(got) < len(payload):
                    got += p[3:]
                    expected += 1
                    s.sendto(struct.pack('>HBB', sid, nr, 1), addr)
                elif nr == expected:
                    s.sendto(struct.pack('>HBBI', sid, nr, 1, crc32c(got)), addr)
                    log.append('done')
                    return
                else:
                    s.sendto(struct.pack('>HBB', sid, (expected - 1) & 0xFF, 1), addr)
        except socket.timeout:
            log.append('timeout')
    t = threading.Thread(target=server); t.start()
    out = subprocess.run([FT, 'client', '127.0.0.1', str(port), src, '5'], cwd=d, env=ENV,
                         capture_output=True, text=True, timeout=60).stdout
    t.join()
    check('Client ignoriert ACK fremder Session und falsche ACK-Nummer', 'start' in log)
    check('Client wiederholt verlorenes Datenpaket und beendet korrekt', 'drop1' in log and 'done' in log)
    check('Client nutzt Server-Limit 1 (GBN-Fenster 5 -> effektiv 1)', 'effektives Fenster: 1' in out)
    check('Client meldet CRC OK', 'CRC-32C OK' in out)

def test_client_timeout(port=45200):
    """Kein Server erreichbar: Client muss nach 10 Wiederholungen abbrechen."""
    d = tempfile.mkdtemp()
    open(os.path.join(d, 'x.bin'), 'wb').write(b'x')
    t0 = time.time()
    r = subprocess.run([FT, 'client', '127.0.0.1', str(port), 'x.bin'], cwd=d, env=ENV,
                       capture_output=True, text=True, timeout=120)
    check('Ohne Server: Abbruch nach 10 Wiederholungen mit Fehlermeldung (Exit != 0)',
          r.returncode != 0 and 'Wiederholungen' in r.stderr, f'{time.time()-t0:.1f} s')

if __name__ == '__main__':
    test_server()
    test_client()
    test_client_timeout()
    print(f'\n{sum(results)}/{len(results)} Tests bestanden')
    sys.exit(0 if all(results) else 1)
