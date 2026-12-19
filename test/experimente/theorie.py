#!/usr/bin/env python3
"""Berechnet die theoretisch erwartbaren Durchsaetze (KB/s, 1 KB = 1000 Byte)
fuer SW und GBN und schreibt theo_*.dat fuer gnuplot.

Modell (Herleitung siehe Dokumentation):
  L    = 1400 Byte Nutzdaten je Paket, n = ceil(F/L) Datenpakete
  RTT  = 2*d + t0     (d = einfache Verzoegerung, t0 = Verarbeitungszeit je Paket)
  RTO  = max(20 ms, RTT + 10 ms)  (TCP-Formel bei kleiner RTT-Varianz, Untergrenze 20 ms)
  q    = (1-p_hin)(1-p_rueck)     Erfolgswahrscheinlichkeit Paket + ACK
  SW:  T = (n+1) * (RTT + W(RTO)) + RTT + W(1 s)   [Startpaket mit 1 s]
       W(R) = sum_k (1-q)^k * min(R*2^(k-1), 3 s)  erwartete Timeout-Wartezeit inkl. Backoff
  GBN: pro Runde werden im Mittel E[k] = (1-p)(1-(1-p)^N)/p Pakete in Reihenfolge
       zugestellt; eine Runde ohne Verlust dauert RTT, mit Verlust RTT + RTO.
"""
import math

L = 1400
T0 = 0.0005      # s, aus Messung bei 0 ms Verzoegerung abgeschaetzt
INIT_RTO = 1.0

def rto_of(rtt, fixed=None):
    return fixed if fixed else max(0.020, rtt + 0.010)

MAX_RTO = 3.0

def wait(fail, rto, fixed=None):
    """Erwartete Wartezeit durch Timeouts, bis ein Paket durchkommt:
    sum_k fail^k * RTO_k mit RTO_k = min(RTO * 2^(k-1), 3 s) (Backoff)."""
    tot, k = 0.0, 1
    while fail ** k > 1e-9 and k < 200:
        r = fixed if fixed else min(rto * 2 ** (k - 1), MAX_RTO)
        tot += fail ** k * r
        k += 1
    return tot

def sw(F, d, pf=0.0, pb=0.0, fixed=None):
    n = math.ceil(F / L)
    rtt = 2 * d + T0
    rto = rto_of(rtt, fixed)
    q = (1 - pf) * (1 - pb)
    t = (n + 1) * (rtt + wait(1 - q, rto, fixed)) + rtt + wait(1 - q, fixed or INIT_RTO, fixed)
    return F / t / 1000

def gbn(F, d, N, pf=0.0, pb=0.0, fixed=None):
    n = math.ceil(F / L)
    rtt = 2 * d + T0
    rto = rto_of(rtt, fixed)
    q = (1 - pf) * (1 - pb)
    extra = (1 - q) / q
    # Start (wie SW) und CRC-Paket (letztes Paket, wartet auf ACK)
    t_start = rtt + wait(1 - q, fixed or INIT_RTO, fixed)
    t_end = rtt + wait(1 - q, rto, fixed)
    if pf == 0:
        ek = N
        t_round = rtt
    else:
        ek = (1 - pf) * (1 - (1 - pf) ** N) / pf
        pn = (1 - pf) ** N
        # nach einem Verlust: Timeout(s) bis das Basis-Paket samt ACK durchkommt
        t_round = pn * rtt + (1 - pn) * (rtt + rto + wait(1 - q, 2 * rto, fixed))
    t_data = max(n / ek * t_round, n * T0)
    return F / (t_start + t_data + t_end) / 1000

def write(name, xs, f):
    with open(f'theo_{name}.dat', 'w') as o:
        for x in xs:
            o.write(f'{x} {f(x):.3f}\n')

delays = [i * 0.5 for i in range(0, 201)]
losses = [i / 100 for i in range(0, 51)]
sizes = [int(10 ** (3 + i / 20)) for i in range(0, 81)]
F = 200_000
write('delay_w1', delays, lambda d: sw(F, d / 1000))
for N in (10, 100):
    write(f'delay_w{N}', delays, lambda d, N=N: gbn(F, d / 1000, N))
write('loss_w1', losses, lambda p: sw(F, 0.010, p, p))
for N in (10, 100):
    write(f'loss_w{N}', losses, lambda p, N=N: gbn(F, 0.010, N, p, p))
write('size_w1', sizes, lambda s: sw(s, 0.010))
for N in (10, 100):
    write(f'size_w{N}', sizes, lambda s, N=N: gbn(s, 0.010, N))
a = [i / 100 for i in range(0, 31)]
write('asym_fwd_w1', a, lambda p: sw(F, 0.010, p, 0))
write('asym_back_w1', a, lambda p: sw(F, 0.010, 0, p))
for N in (10, 100):
    write(f'asym_fwd_w{N}', a, lambda p, N=N: gbn(F, 0.010, N, p, 0))
    write(f'asym_back_w{N}', a, lambda p, N=N: gbn(F, 0.010, N, 0, p))
with open('theo_rto.txt', 'w') as o:
    for N in (1, 10):
        f = (lambda fx: sw(500_000, 0.010, 0.1, 0.1, fx)) if N == 1 else \
            (lambda fx: gbn(500_000, 0.010, 10, 0.1, 0.1, fx))
        o.write(f'w{N} dynamisch {f(None):.2f} KB/s, starr 1 s {f(1.0):.2f} KB/s\n')
print(open('theo_rto.txt').read())
for d in (0, 10, 40, 100):
    print('delay', d, 'SW', round(sw(F, d/1000), 1), 'GBN10', round(gbn(F, d/1000, 10), 1), 'GBN100', round(gbn(F, d/1000, 100), 1))
for p in (0.1, 0.3, 0.5):
    print('loss', p, 'SW', round(sw(F, .01, p, p), 1), 'GBN10', round(gbn(F, .01, 10, p, p), 1), 'GBN100', round(gbn(F, .01, 100, p, p), 1))
