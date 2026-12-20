Тестовые видеофайлы полностью синтетические (цветные тестовые полосы и синусоидальный тон).
Они созданы только для инструментальных тестов LibVLC и не содержат сторонних каналов.

Пример создания sample.ts с помощью FFmpeg:
ffmpeg -f lavfi -i 'testsrc2=size=160x90:rate=10:duration=4' -f lavfi -i 'sine=frequency=440:duration=4' -c:v libx264 -preset ultrafast -tune zerolatency -g 20 -pix_fmt yuv420p -c:a aac -b:a 32k -f mpegts stream/sample.ts

Для DASH: те же источники, -map 0:v -map 1:a -c:v libx264 -preset ultrafast -g 20 -pix_fmt yuv420p -c:a aac -b:a 32k -seg_duration 2 -use_template 0 -use_timeline 0 -f dash dash/sample.mpd
