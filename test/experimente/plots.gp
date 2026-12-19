# Erzeugt die Diagramme der Experimente (Messung mit Fehlerbalken min/max ueber 3 Seeds,
# Linien = theoretisch berechnete Werte aus theorie.py)
set terminal svg size 760,470 dynamic font "DejaVu Sans,12"
set grid lc rgb "#dddddd"
set key outside right top box opaque
set style line 1 lc rgb "#1f77b4" lw 2 pt 7 ps 0.8
set style line 2 lc rgb "#d62728" lw 2 pt 5 ps 0.8
set style line 3 lc rgb "#2ca02c" lw 2 pt 9 ps 0.9
set ylabel "Durchsatz [KB/s]"
set logscale y
set format y "%g"

set output "delay.svg"
set title "Durchsatz über Verzögerung (je Richtung), ohne Verluste, 200 KB"
set xlabel "Verzögerung d [ms]"
plot "delay_w1.dat"   u 1:2:3:4 w yerrorbars ls 1 t "SW Messung", \
     "theo_delay_w1.dat" u 1:2 w lines ls 1 dt 2 t "SW Theorie", \
     "delay_w10.dat"  u 1:2:3:4 w yerrorbars ls 2 t "GBN N=10 Messung", \
     "theo_delay_w10.dat" u 1:2 w lines ls 2 dt 2 t "GBN N=10 Theorie", \
     "delay_w100.dat" u 1:2:3:4 w yerrorbars ls 3 t "GBN N=100 Messung", \
     "theo_delay_w100.dat" u 1:2 w lines ls 3 dt 2 t "GBN N=100 Theorie"

set output "loss.svg"
set title "Durchsatz über Paketverlustrate (beide Richtungen), d = 10 ms, 200 KB"
set xlabel "Verlustrate p"
plot "loss_w1.dat"   u 1:2:3:4 w yerrorbars ls 1 t "SW Messung", \
     "theo_loss_w1.dat" u 1:2 w lines ls 1 dt 2 t "SW Theorie", \
     "loss_w10.dat"  u 1:2:3:4 w yerrorbars ls 2 t "GBN N=10 Messung", \
     "theo_loss_w10.dat" u 1:2 w lines ls 2 dt 2 t "GBN N=10 Theorie", \
     "loss_w100.dat" u 1:2:3:4 w yerrorbars ls 3 t "GBN N=100 Messung", \
     "theo_loss_w100.dat" u 1:2 w lines ls 3 dt 2 t "GBN N=100 Theorie"

set output "size.svg"
set title "Durchsatz über Dateigröße, d = 10 ms, keine Verluste"
set xlabel "Dateigröße [Byte]"
set logscale x
set xrange [700:1.5e7]
set format x "10^{%L}"
plot "size_w1.dat"   u 1:2:3:4 w yerrorbars ls 1 t "SW Messung", \
     "theo_size_w1.dat" u 1:2 w lines ls 1 dt 2 t "SW Theorie", \
     "size_w10.dat"  u 1:2:3:4 w yerrorbars ls 2 t "GBN N=10 Messung", \
     "theo_size_w10.dat" u 1:2 w lines ls 2 dt 2 t "GBN N=10 Theorie", \
     "size_w100.dat" u 1:2:3:4 w yerrorbars ls 3 t "GBN N=100 Messung", \
     "theo_size_w100.dat" u 1:2 w lines ls 3 dt 2 t "GBN N=100 Theorie"
unset logscale x
set autoscale x
set format x "%g"

set output "asym.svg"
set title "Asymmetrische Störung, d = 10 ms, 200 KB"
set xlabel "Verlustrate nur Hinweg (durchgezogen) bzw. nur Rückweg (gestrichelt)"
plot "asym_fwd_w1.dat"    u 1:2:3:4 w yerrorlines ls 1 t "SW Hinweg", \
     "asym_back_w1.dat"   u 1:2:3:4 w yerrorlines ls 1 dt 2 t "SW Rückweg", \
     "asym_fwd_w10.dat"   u 1:2:3:4 w yerrorlines ls 2 t "GBN 10 Hinweg", \
     "asym_back_w10.dat"  u 1:2:3:4 w yerrorlines ls 2 dt 2 t "GBN 10 Rückweg", \
     "asym_fwd_w100.dat"  u 1:2:3:4 w yerrorlines ls 3 t "GBN 100 Hinweg", \
     "asym_back_w100.dat" u 1:2:3:4 w yerrorlines ls 3 dt 2 t "GBN 100 Rückweg"
