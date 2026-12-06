# Как собрать плагин на GitHub

1. Зайди на github.com и создай новый репозиторий (New repository), например LoomHammer. Можно приватный.
2. Нажми "uploading an existing file" (или Add file -> Upload files).
3. Распакуй архив LoomHammer.zip и перетащи ВСЁ содержимое папки (pom.xml, src, .github, .gitignore) в окно загрузки.
   ВАЖНО: папка .github должна загрузиться - в ней сборка. Если она не загрузилась через браузер
   (скрытая папка), создай файл вручную: Add file -> Create new file, имя .github/workflows/build.yml
   и вставь содержимое из архива.
4. Нажми Commit changes.
5. Открой вкладку Actions. Сборка стартует сама (зелёная галочка через 1-2 минуты).
   Если не стартовала: Actions -> Build plugin -> Run workflow.
6. Открой завершённую сборку, внизу в разделе Artifacts скачай LoomHammer.
   Внутри будет LoomHammer.jar.
7. Закинь jar в папку plugins сервера (Paper 1.20.x, нужен WorldGuard), перезапусти сервер.
