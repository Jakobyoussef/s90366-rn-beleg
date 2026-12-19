#!/usr/bin/env python3
"""Fuehrt die Durchsatz-Experimente aus und schreibt .dat-Dateien fuer gnuplot.

Aufruf: python3 run.py <experiment> [basisport]
Experimente: delay, loss, size, asym, rto
Fuer jede Messung wird ein eigener Server gestartet (Kanalsimulation fuer den
Rueckweg im Server, fuer den Hinweg im Client, jeweils mit eigenem Seed).
"""
import os, re, subprocess, sys, tempfile, time, statistics

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
FT = os.path.join(ROOT, 'filetransfer')
SEEDS = [1, 2, 3]
ENV = dict(os.environ, JAVA_TOOL_OPTIONS='', _JAVA_OPTIONS='')

def make_file(size, d):
    p = os.path.join(d, f'f{size}.bin')
    if not os.path.exists(p):
        with open(p, 'wb') as f:
            f.write(os.urandom(size))
    return p

def run_once(port, size, window, loss_fwd, loss_back, delay, seed, extra='', tmo=900):
    work = tempfile.mkdtemp(prefix='exp')
    srvdir = os.path.join(work, 'srv'); os.mkdir(srvdir)
    f = make_file(size, work)
    sopts = f'-Dft.loss={loss_back} -Dft.delay={delay} -Dft.seed={seed*1000+7}'
    copts = f'-Dft.loss={loss_fwd} -Dft.delay={delay} -Dft.seed={seed} {extra}'
    srv = subprocess.Popen([FT, 'server', str(port)], cwd=srvdir, env=dict(ENV, FT_OPTS=sopts),
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(0.6)
    rate = None
    try:
        out = subprocess.run([FT, 'client', 'localhost', str(port), f, str(window)], cwd=work,
                             env=dict(ENV, FT_OPTS=copts), capture_output=True, text=True, timeout=tmo).stdout
        m = re.search(r'RESULT bytes=(\d+) seconds=([\d.]+) rate_kBps=([\d.]+) retrans=(\d+)', out)
        if m and 'CRC-32C OK' in out:
            rate = float(m.group(3))
    except subprocess.TimeoutExpired:
        pass
    srv.kill(); srv.wait()
    subprocess.run(['rm', '-rf', work])
    return rate

def series(name, xs, fn, port):
    """fn(x, seed, port) -> rate; schreibt x mean min max r1 r2 r3"""
    path = os.path.join(HERE, name + '.dat')
    with open(path, 'w') as out:
        out.write('# x mean min max ' + ' '.join(f'seed{s}' for s in SEEDS) + '\n')
        for x in xs:
            rs = []
            for s in SEEDS:
                r = None
                for _ in range(3):  # Wiederholung, falls Port belegt o.ae.
                    r = fn(x, s, port); port += 1
                    if r is not None:
                        break
                rs.append(r)
                print(name, x, s, r, flush=True)
            ok = [r for r in rs if r is not None]
            if ok:
                out.write(f'{x} {statistics.mean(ok):.3f} {min(ok):.3f} {max(ok):.3f} '
                          + ' '.join('nan' if r is None else f'{r:.3f}' for r in rs) + '\n')
            else:
                out.write(f'{x} nan nan nan nan nan nan\n')
            out.flush()
    return port

def main():
    exp = sys.argv[1]
    port = int(sys.argv[2]) if len(sys.argv) > 2 else 20000  # ausserhalb der ephemeren Ports
    size = 200_000
    only = [int(w) for w in sys.argv[3].split(',')] if len(sys.argv) > 3 else None
    if exp == 'delay':
        for w in (1, 10, 100):
            port = series(f'delay_w{w}', [0, 5, 10, 20, 40, 60, 80, 100],
                          lambda d, s, p: run_once(p, size, w, 0, 0, d, s), port)
    elif exp == 'loss':
        for w in (only or (1, 10, 100)):
            port = series(f'loss_w{w}', [0, 0.05, 0.1, 0.2, 0.3, 0.4, 0.5],
                          lambda l, s, p: run_once(p, size, w, l, l, 10, s, '-Dft.maxRetries=100'), port)
    elif exp == 'size':
        for w, sizes in ((1, [1000, 3000, 10000, 30000, 100000, 300000, 1000000]),
                         (10, [1000, 3000, 10000, 30000, 100000, 300000, 1000000, 3000000, 10000000]),
                         (100, [1000, 3000, 10000, 30000, 100000, 300000, 1000000, 3000000, 10000000])):
            port = series(f'size_w{w}', sizes, lambda sz, s, p: run_once(p, sz, w, 0, 0, 10, s), port)
    elif exp == 'asym':
        for w in (1, 10, 100):
            port = series(f'asym_fwd_w{w}', [0, 0.1, 0.2, 0.3],
                          lambda l, s, p: run_once(p, size, w, l, 0, 10, s, '-Dft.maxRetries=100'), port)
            port = series(f'asym_back_w{w}', [0, 0.1, 0.2, 0.3],
                          lambda l, s, p: run_once(p, size, w, 0, l, 10, s, '-Dft.maxRetries=100'), port)
    elif exp == 'rto':
        big = 500_000
        for w in (1, 10):
            port = series(f'rto_dyn_w{w}', [0.1], lambda l, s, p: run_once(p, big, w, l, l, 10, s), port)
            port = series(f'rto_fix_w{w}', [0.1],
                          lambda l, s, p: run_once(p, big, w, l, l, 10, s, '-Dft.fixedRto=1000'), port)

if __name__ == '__main__':
    main()
