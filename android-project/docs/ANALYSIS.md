# Анализ OSNOVA_Montazher для переноса на Android

## Что в архиве
Набор инструментов для Claude Code на macOS и Windows, а не Android-проект:
- skills: cut-by-sound, montazh-zamki, video-effects, vizavi-motion, humanizer, banner-design;
- правила: ПРАВИЛА_МОНТАЖА.md, ПРАВИЛА_ГРАФИКИ.md, dot_claude/CLAUDE.md;
- Python: faster-whisper / mlx-whisper, Silero VAD, MediaPipe, OpenCV, numpy, pyloudnorm;
- Remotion (React/Node) для графики, Playwright для рендера;
- установщики install/mac.sh, windows.ps1, setup.py.

## Что переносится
- Резка по звуку (cutsnap.py): огибающая громкости 30 мс, порог по 20-му перцентилю + 12 дБ,
  растяжка конца куска до 120 мс тишины, воздух 60 мс, резка по кадровой сетке.
  В v0.1 перенесены окно 30 мс, порог и отступы (keepMs по режиму).
- Правила монтажа переведены в пресеты режимов (minPauseMs, keepMs).
- Идея «текст решает что оставить, звук решает где резать» пригодна для будущих субтитров.

## Что не переносится
- lico_kadra, ruki_kadra: Mach-O arm64, работают только на macOS.
- Установщики, Remotion, Playwright, зависимость от Claude Code.
- Python-модели (Whisper, Silero, MediaPipe) требуют замены на Android-совместимые аналоги.

## Не проверено
В среде сборки нет доступа к Google Maven и Android SDK, поэтому сборка и запуск
на эмуляторе выполняются через GitHub Actions.
