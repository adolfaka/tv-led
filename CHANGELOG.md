# What's new · Что нового

Each version's section becomes the notes of its release on GitHub. Write it before you tag the version.
Раздел каждой версии становится описанием её релиза на GitHub. Пишите его до метки версии.

## 1.6.0

- Choose Yandex Smart Home or, on supported TVs, **Matter without Yandex** on first start. You can skip setup and connect lights later.
- The home screen shows your active profile. Open **Screen zones**, choose a light and press ◀ ▶ to change the part of the picture it follows. The larger preview highlights that area even when the backlight is off.
- Focused settings are easier to read. Pairing a new light over Matter no longer shows a warning about a missing Yandex key.

---

- При первом запуске выберите «Дом с Алисой» или, на совместимых телевизорах, **Matter без Яндекса**. Настройку можно пропустить и подключить светильники позже.
- На главном экране виден активный профиль. Откройте **Зоны экрана**, выберите светильник и кнопками ◀ ▶ укажите, откуда брать цвет. На увеличенном превью выбранная область видна даже при выключенной подсветке.
- Текст выбранных пунктов меню стал контрастнее. При подключении нового светильника по Matter больше не появляется лишнее предупреждение об отсутствии ключа Яндекса.

## 1.5.0

- Choose **Cinema, Games, Sport, Night or Vivid**. Switch back to **Custom** to restore your settings. Editing brightness, saturation or reaction saves a new Custom profile.
- **Adaptive** reaction smooths small color changes and speeds up on cuts. **Soften flashes** delays sudden brightness increases by 0.2 seconds.
- Set the **Sleep timer** while the backlight runs. After 15, 30, 60 or 90 minutes the selected lights turn off, even on pause. Screen colors fade over the last 30 seconds. The TV stays on.
- When the TV restarts itself in standby, *Start with the TV* no longer turns the lights on: the backlight waits for the screen and leaves the lights as they are until then.
- VLC: with *Hardware acceleration → Disabled* and 1080p video its colors reach the lights (see the README).

---

- Выберите **Кино, Игры, Спорт, Ночь** или **Насыщенный**. Профиль **Свой** вернёт ваши настройки. Изменение яркости, насыщенности или реакции сохраняет новый профиль «Свой».
- Реакция **Адаптивно** сглаживает небольшие изменения цвета и ускоряет переход при смене сцены. **Смягчать вспышки** задерживает резкое повышение яркости на 0,2 секунды.
- Включите **Таймер сна** во время работы подсветки. Через 15, 30, 60 или 90 минут выбранные светильники погаснут даже на паузе. Последние 30 секунд подсветка по цветам экрана плавно тускнеет. Телевизор останется включённым.
- Когда телевизор сам перезагружается во сне, «Запускать при включении ТВ» больше не включает светильники: подсветка ждёт экрана и до тех пор их не трогает.
- VLC: с *Аппаратным ускорением → Отключено* и видео 1080p его цвета доходят до светильников (см. README).

## 1.4.1

- **Blink** on a light's screen makes it blink for real: three times in blue over Matter, once for a while through
  Yandex; the backlight waits meanwhile, then the light goes back. The Yandex strip ignored Matter's own "show
  yourself" command, so nothing happened.
- An app with a scene of its own (VK Video…) stops the capture at once, before its scene goes out through Yandex
  (that can take seconds, enough for the video to freeze). A moment between two apps, when the TV names none, no
  longer ends the pause.

---

- **«Мигнуть»** на экране светильника теперь действительно мигает: три раза синим через Matter, один раз подольше
  через Яндекс; подсветка тем временем ждёт, потом светильник возвращается как был. Лента Яндекса пропускала
  Matter-команду «покажи себя», и ничего не происходило.
- Приложение со своей сценой (VK Видео…) останавливает захват сразу, ещё до того, как его сцена уйдёт через Яндекс
  (это бывает несколько секунд, и видео успевало зависнуть). Миг между двумя приложениями, когда ТВ не называет
  ни одного, больше не снимает паузу.

## 1.4.0

- **Window over the screen.** Turn it on under *About*, and while the backlight runs a small window in a corner
  shows over any app what TV LED sees: the live picture with its zones, the pause or "Follows the screen", frames a
  second and how fast the lights answer. The remote stays with the app; the capture sees the window black, and the
  colors leave its place out.

---

- **Окошко поверх экрана.** Включите его в разделе «О приложении», и пока работает подсветка, маленькое окошко в
  углу показывает поверх любого приложения, что видит TV LED: живую картинку с зонами, паузу или «Следует за
  экраном», кадры в секунду и как быстро отвечают светильники. Пульт остаётся у приложения; захват видит окошко
  чёрным, и его место в цвета не попадает.

## 1.3.0

- A light without the pause's scene (a lamp that has no *Gaming*, say) no longer keeps the screen's last color for
  the whole pause: it does what *On stop* says (back to its earlier color, off, or as it is). The scene's row on
  the home screen names such lights.
- **Each light's own brightness and white balance.** In *Lights*, a light's card has *Brightness* (10–100% of the
  common one: a lamp by the sofa can glow softer than the strip) and *Its white balance* (added to the common one,
  for a light whose white looks different). A change shows on that light alone for a few seconds.
- **Lights on Matter react faster.** They get colors three times as often as lights through the cloud (every
  0.25 s at *Normal*), with matching fades; the cloud keeps its pace. An error in the cloud no longer holds them
  up.
- **Matter on 64-bit TVs.** TV LED's Matter part used to be built for 32-bit ARM only, and a TV that runs apps as
  64-bit (most new ones) showed no Matter options at all. It now comes for both.

---

- Светильник без сцены паузы (например, лампа без *Игры*) больше не горит всю паузу последним цветом с экрана: он
  делает то, что выбрано в *Выключение подсветки* (прежний цвет, выключиться или оставить). Строка сцены на главном
  экране называет такие светильники.
- **Своя яркость и свой баланс белого у каждого светильника.** В *Светильниках* в карточке светильника есть
  *Яркость* (10–100% от общей: лампа у дивана может светить мягче ленты) и *Свой баланс белого* (добавляется к
  общему, если у светильника белый другого оттенка). Изменение несколько секунд показывается только на этом
  светильнике.
- **Светильники на Matter реагируют быстрее.** Они получают цвета втрое чаще, чем светильники через облако (каждые
  0,25 с при *Обычно*), с плавными переходами под этот темп; облако работает в прежнем темпе. Ошибка облака их
  больше не задерживает.
- **Matter на 64-битных телевизорах.** Часть TV LED для Matter была собрана только для 32-битного ARM, и на
  телевизоре, который запускает приложения как 64-битные (таких большинство среди новых), настроек Matter не было
  вовсе. Теперь она есть для обоих.

## 1.2.0

- **Video no longer freezes in VK Video and similar players on a Yandex TV.** Some apps send video from the
  chip's decoder straight to the screen, and any capture stopped it. TV LED now spots such video on its own, about
  2 seconds before its first frame, stops the capture and turns on the *On protected video* scene. The backlight
  comes back a few seconds after the video closes. No app needs a scene in *Apps* for this any more; one there
  still picks that app's own scene.
- Apps that draw video themselves (Soap4u, SmartTube with its Ambilight fix) keep their colors, after a 2–3 s rest
  when a video starts.
- **The protected video scene comes on in a second, not ten.** On a Yandex TV, TV LED sees protected video (Apple
  TV and the like) itself, so the scene starts a moment into a film or a trailer, even with the player's buttons on
  screen, instead of a dim white for 10 seconds. Menus with a preview playing behind them keep their colors.
- On HDMI (a console, a set-top box) a Yandex TV no longer mirrors the screen in the background: the capture stops
  until you leave the input, which leaves the TV more room for the game.
- The capture keeps an even pace: frames come at the rate asked for (12 a second, not 9–10 with gaps), so colors
  follow the picture more evenly.
- Pause scenes go out one at a time: an app's own scene is no longer covered by an earlier one arriving late.

---

- **Видео в VK Видео и похожих плеерах на телевизоре Яндекса больше не замирает.** Некоторые приложения выводят
  видео из декодера чипа прямо на экран, и любой захват его останавливал. Теперь TV LED сам замечает такое видео
  примерно за 2 секунды до первого кадра, останавливает захват и включает сцену *При защищённом видео*. Подсветка
  возвращается через несколько секунд после закрытия видео. Сцена в *Приложениях* для этого больше не нужна, но
  если она задана, у приложения будет своя сцена.
- Приложения, которые рисуют видео сами (Soap4u, SmartTube с исправлением для Ambilight), по-прежнему дают цвета —
  после паузы в 2–3 с в начале видео.
- **Сцена на защищённом видео включается за секунду, а не за десять.** На ТВ Яндекса TV LED сам видит защищённое
  видео (Apple TV и т. п.), поэтому сцена включается сразу после начала фильма или трейлера, даже если на экране
  кнопки плеера, а не после 10 секунд тусклого белого. Меню с превью на фоне сохраняет цвета.
- На HDMI (приставка, ресивер) телевизор Яндекса больше не снимает экран в фоне: захват останавливается, пока вы не
  уйдёте со входа, и у телевизора остаётся больше ресурсов для игры.
- Захват идёт ровным шагом: кадры приходят с заданной частотой (12 в секунду, а не 9–10 с провалами), и цвета
  следуют за картинкой ровнее.
- Сцены пауз отправляются по очереди: собственную сцену приложения больше не перекрывает запоздавшая предыдущая.

## 1.1.0

- **Connect a brand-new Matter light over Bluetooth — no other app needed.** Reset the light, then send its code
  and your Wi-Fi from a phone (point the camera at a QR code) or type them with the remote; TV LED connects it over
  Bluetooth and can share it on to the Дом с Алисой app. Before, a light had to be paired in another Matter app
  first. The Wi-Fi password goes only to the light and isn't saved.
- **Use a light that's on Matter only, without Yandex.** Such a light needs no token: its colors go straight over
  your home network, and TV LED plays its pause scenes itself.
- **Pause scenes play on the Matter light directly, without the cloud.** The scene for a pause (HDMI, sleep, an
  app) is played over your network, so it starts at once; flame scenes flicker gently.
- **More light controls.** A brightness range (least in dark scenes, most in bright ones), a night limit over a
  time window you set, color vividness, and white balance.
- **HDMI inputs are spotted instantly on a Yandex TV.** TV LED reads the active input from the TV's firmware
  directly, in-process, instead of asking over the debugging bridge, so a switch to HDMI (a console, say) pauses
  the backlight sooner. Other TVs keep the previous way.
- A redesigned *Lights* screen.

---

- **Подключение новой Matter-лампы по Bluetooth — без других приложений.** Сбросьте светильник, затем отправьте
  его код и ваш Wi-Fi с телефона (наведите камеру на QR-код) или введите их пультом; TV LED подключит его по
  Bluetooth и может поделиться им с приложением «Дом с Алисой». Раньше светильник нужно было сперва подключить в
  другом приложении Matter. Пароль Wi-Fi уходит только в светильник и не сохраняется.
- **Светильник только на Matter, без Яндекса.** Такому светильнику не нужен токен: цвета идут напрямую по домашней
  сети, а сцены паузы TV LED проигрывает сам.
- **Сцены паузы идут на Matter-светильник напрямую, без облака.** Сцена для паузы (HDMI, сон, приложение)
  проигрывается по вашей сети и включается сразу; сцены-«огоньки» мягко мерцают.
- **Больше настроек света.** Диапазон яркости (меньше в тёмных сценах, больше в ярких), ночной предел в заданном
  промежутке времени, насыщенность цвета и баланс белого.
- **Вход HDMI распознаётся мгновенно на телевизоре Яндекса.** TV LED читает активный вход прямо из прошивки, внутри
  процесса, а не спрашивает через отладочный мост, поэтому переключение на HDMI (например, на приставку) ставит
  подсветку на паузу раньше. На других телевизорах — прежний способ.
- Обновлённый экран «Светильники».

## 1.0.8

- **Faster colors over Matter.** A light that speaks Matter over Wi-Fi (the Yandex LED strip does) can now take its
  colors from the TV directly, over your home network, instead of through Yandex's cloud: they change sooner and
  more smoothly. *Lights* → *Matter* joins a light with the code of a pairing window another Matter app opened, and
  can share it on. Scenes and whites still go through Yandex, and if the light doesn't answer, colors go through the
  cloud for a while. How to set it up: *Matter: faster colors* in the README.
- The APK grew to about 5 MB: it carries the Matter SDK (for TVs with an ARM processor).

---

- **Быстрые цвета по Matter.** Светильник, который понимает Matter по Wi-Fi (лента Яндекса понимает), теперь может
  получать цвета от телевизора напрямую, по домашней сети, а не через облако Яндекса: они меняются раньше и плавнее.
  *Светильники* → *Matter* подключает светильник по коду окна подключения, которое открыло другое приложение
  Matter, и может поделиться им дальше. Сцены и белый свет по-прежнему идут через Яндекс, а если светильник не
  отвечает, цвета на время идут через облако. Как настроить — в разделе *Matter: быстрые цвета* в README.
- APK вырос примерно до 5 МБ: в нём Matter SDK (для телевизоров с процессором ARM).

## 1.0.7

- **A light removed and added again in Yandex works again.** It comes back with a new id, and the old one used to
  stay chosen: hidden from *Lights*, it couldn't be unchosen, and Yandex refused every command sent with it. The
  app now drops chosen lights that Yandex no longer has, on *Lights* and when the backlight starts.

---

- **Светильник, удалённый и заново добавленный в Яндекс, снова работает.** Он возвращается с новым id, а прежний
  оставался выбранным: на экране «Светильники» его не было видно, снять выбор было нельзя, и Яндекс отклонял все
  команды вместе с ним. Теперь приложение убирает из выбора светильники, которых больше нет в Яндексе, на экране
  «Светильники» и при запуске подсветки.

## 1.0.6

- **Subtitles no longer break the scene on protected video.** Apple TV draws subtitles over its protected film,
  and they reach the capture: each one used to end the pause (a warm white) until the scene came back 10 s later.
  A dark screen with a little text now still counts as protected video. White titles on black in other video may
  bring the scene on too, until the picture comes back.
- **Autostart answers only the TV's own start.** The app's start-up receiver now ignores anything another app
  might send it.
- **Nothing goes to backups**, on Android 12 and newer too: no cloud backup, no transfer to another device.
- **Checked on every build**: Android lint on each change, and a release is published only when its APK is signed
  with the key installed copies trust.

---

- **Субтитры больше не сбивают сцену на защищённом видео.** Apple TV рисует субтитры поверх защищённого фильма, и
  они попадают в захват: каждый субтитр снимал паузу (тёплый белый), пока через 10 секунд не возвращалась сцена.
  Теперь тёмный экран с небольшим текстом по-прежнему считается защищённым видео. Белые титры на чёрном в другом
  видео тоже могут включить сцену, пока не вернётся картинка.
- **Автозапуск слушает только включение телевизора.** Приложение больше не реагирует на сигналы запуска от других
  приложений.
- **Ничего не попадает в резервные копии**, теперь и на Android 12 и новее: ни облачной копии, ни переноса на
  другое устройство.
- **Проверки при каждой сборке**: Android lint на каждое изменение, а релиз публикуется, только если APK подписан
  ключом, которому доверяют установленные копии.

## 1.0.5

- **A sturdier link to the TV's debugging.** The capture's library (dadb 2.0) no longer mixes up the picture's
  stream with the checks for HDMI and apps that run beside it, and a stalled connection is noticed and rebuilt
  quickly instead of hanging.
- **Up-to-date build tools and libraries**: Android Gradle Plugin 9.5, Kotlin 2.5, Gradle 9.9, tv-material 1.1.
  Nothing changes in how the app looks or works.

---

- **Надёжнее связь с отладкой телевизора.** Библиотека захвата (dadb 2.0) больше не путает поток картинки с
  проверками HDMI и приложений, которые идут рядом, а зависшее соединение быстро замечается и пересоздаётся.
- **Свежие инструменты сборки и библиотеки**: Android Gradle Plugin 9.5, Kotlin 2.5, Gradle 9.9, tv-material 1.1.
  Внешне и в работе приложения ничего не меняется.

## 1.0.4

- **Steadier black bars.** The bars of a film are found as before, but now they hold: a dark scene or a flash no
  longer makes them jump, and subtitles in a bar don't count as a picture.
- **Smoother, and to the end.** Colors glide by time, not by frames, so they're as smooth on a still picture as on
  a moving one, and a picture that stops changing is reached in full (it used to stop halfway).
- **White balance.** A new setting next to *Saturation*: warmer or cooler, 3 steps each way, for lights that show
  white bluish or yellowish.
- **Fewer needless commands.** A change is sent when it can be seen: brightness steps are relative to the
  brightness, and a hue matters less in a pale color. Fewer requests in bright scenes, more care in dark ones.

---

- **Чёрные полосы держатся ровно.** Полосы фильма определяются как раньше, но теперь не прыгают в тёмных сценах и
  от вспышек, а субтитры в полосе не считаются картинкой.
- **Плавно и до конца.** Цвет перетекает по времени, а не по кадрам: одинаково плавно на движущейся и на
  застывшей картинке, и застывшая картинка достигается полностью (раньше цвет мог остановиться на полпути).
- **Баланс белого.** Новая настройка рядом с «Насыщенностью»: теплее или холоднее, по 3 шага, для светильников,
  у которых белый синеватый или желтоватый.
- **Меньше лишних команд.** Изменение отправляется, когда его видно: шаг яркости зависит от самой яркости, а
  оттенок бледного цвета важен меньше. В ярких сценах запросов меньше, в тёмных — точнее.

## 1.0.3

- **The backlight comes back after an update.** If it was on, it turns itself on again once the update is
  installed.
- **Night brightness.** At night (23:00 to 7:00 by default, the hours are yours to set) the lights are no brighter
  than 70, 50, 30 or 15%. Off by default.
- **New colors.** The app and the phone page now use the logo's sky blue and violet.
- **Gentler with Yandex.** When Yandex asks to slow down or has trouble, the app waits longer before the next
  command (as long as Yandex asks, up to 2 minutes) and says so on the home screen.
- **Protected video recognized reliably.** A Yandex TV gives SmartTube's video as an even dark gray, not pure
  black: it now counts as protected video too, so the scene comes on instead of a dim warm white.
- **A scene for each app.** *Apps* in the settings: pick a scene for an app, and while it's on screen the backlight
  pauses on it, right away (SmartTube on *Romance*, say). On Yandex TVs.
- **A sturdier key page.** A malformed request can no longer stop the app, a slow sender can't hold the page, and
  the page can't be shown inside another site.

---

- **Подсветка возвращается после обновления.** Если она работала, то после установки обновления включится сама.
- **Ночная яркость.** Ночью (по умолчанию с 23:00 до 7:00, часы можно поменять) светильники не ярче 70, 50, 30 или
  15%. По умолчанию выключена.
- **Новые цвета.** Приложение и страница на телефоне теперь в голубых и фиолетовых цветах логотипа.
- **Бережнее к Яндексу.** Если Яндекс просит подождать или у него сбой, приложение дольше ждёт перед следующей
  командой (сколько просит Яндекс, до 2 минут) и пишет об этом на главном экране.
- **Защищённое видео распознаётся надёжно.** ТВ Яндекса отдаёт видео SmartTube ровным тёмно-серым, а не чёрным:
  теперь это тоже считается защищённым видео, и включается сцена, а не тусклый тёплый белый.
- **Сцена для каждого приложения.** «Приложения» в настройках: выберите сцену для приложения, и пока оно на экране,
  подсветка сразу стоит на паузе с этой сценой (например, SmartTube — «Романтика»). На ТВ Яндекса.
- **Надёжнее страница для ключа.** Испорченный запрос больше не может остановить приложение, медленный отправитель
  не займёт страницу, а саму страницу нельзя встроить в чужой сайт.

## 1.0.1

The first release.

- The screen's colors on Yandex Smart Home lights, a part of the screen for each light.
- Scenes while paused: *Gaming* on HDMI, *Night* while the TV sleeps, a scene of your choice on video that can't be
  captured (SmartTube and the like).
- The Yandex key from a phone by QR code.
- Capture through the TV's own debugging on Yandex TVs, Android's screen capture elsewhere.
- Updates from GitHub's releases, from inside the app.
- English and Russian.

---

Первый выпуск.

- Цвета экрана на светильниках «Дома с Алисой», у каждого своя часть экрана.
- Сцены на паузах: «Игра» на HDMI, «Ночь», пока телевизор спит, и сцена на выбор на видео, которое не попадает в
  захват (SmartTube и т. п.).
- Ключ Яндекса с телефона по QR-коду.
- Захват через отладку самого телевизора на ТВ Яндекса, стандартный захват Android на остальных.
- Обновления из релизов GitHub прямо в приложении.
- Английский и русский.
