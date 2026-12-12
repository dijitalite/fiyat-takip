#!/data/data/com.termux/files/usr/bin/sh
# Telefon açılınca ev ajanını başlatır (Termux:Boot uygulaması ile).
termux-wake-lock
cd ~/fiyat-takip || exit 1
git pull -q
python ajan/ev_ajani.py calis >> ~/fiyat_ajan.log 2>&1
