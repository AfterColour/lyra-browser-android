# Privacy · Конфиденциальность

Lyra has no accounts, no telemetry and no ads. The project runs no servers of its own and
collects nothing about you. Your history, bookmarks, notes, tasks, settings and site data stay on your phone,
in the app's own storage, and are left out of Android's backups, unless you turn on sync (see the table).

Sites you open see what any browser sends them. Apart from that, Lyra itself contacts these
services:

| What | Service | What it receives |
|---|---|---|
| Ad and tracker filter lists, when the ad blocker is on, about every four days | `easylist.to`, `easylist-downloads.adblockplus.org` | a request for the list file |
| List of deceptive sites, once a day, when the warnings about them are on | `phish.co.za` (the Phishing.Database project) | a request for the list file; the addresses you open are looked up on the phone and sent nowhere |
| Looking for a new version of Lyra, once a day, and its download; you can turn this off in Settings | `raw.githubusercontent.com`, `github.com` | a request for the file |
| The picture of the day, once a day and only if you choose it as the wallpaper | `www.bing.com` | a request for the picture |
| An extension, only when you tap “Add to Lyra” or update it | `clients2.google.com` and `clients2.googleusercontent.com`, or `addons.mozilla.org` | a request for the extension |
| Translation, only when you translate a page: that page and the next ones in the same tab, until you tap “Show original” | `translate.googleapis.com`, or `api-free.deepl.com` or `api.deepl.com` if you choose DeepL | the text of the page and the language to translate into; DeepL also gets the key you entered |
| Sync of bookmarks and open tabs, and of history, settings and passwords if you add them, only when you turn it on | the storage you choose: your own server over WebDAV (the address you enter) or, where Lyra offers it, a hidden folder of its own in your Google Drive (`googleapis.com`) | encrypted files; the key stays on your devices, so the storage sees their sizes and times but not what is in them. A server also gets the login and app password you entered |
| The weather, only if you put it on the start page and choose a city; at most every half an hour while the page is open | `api.open-meteo.com`, `geocoding-api.open-meteo.com` | the coordinates of that city, not of yours; the name you type when you look for a city |
| Notifications of sites while Lyra is closed, only for sites that you allow to show them and that ask for this; you can turn it off in Settings | Google Play services on your phone, and `fcm.googleapis.com` where the site sends them | that Lyra gets messages, when, how large they are, and a public key of the site; what is in them is encrypted for your phone |

Passwords that you let Lyra save are in an encrypted file on your phone, and the key to it is protected
by Android's keystore. They are not sent anywhere unless you turn on their sync (see the table), and a page gets one only when
you pick it. They are lost if you uninstall Lyra or delete its data, unless you export or sync them first. If you choose your phone's
password service in Settings instead, that service sees the sign-in forms, under its own privacy policy.

Extensions are made by others. Before you add one, Lyra shows which sites it can read and change and what
else it can do. What it does with that is up to its maker and their privacy policy. Extensions do not run in
private tabs.

What you search for goes to the search engine you chose in Settings, once you send it. Suggestions
while you type are made on the phone. Site icons are loaded from the sites themselves,
and so are the name and the larger icon when you put a site on the home screen.

When a page stops working, Lyra offers a report about it. It has the version of Lyra, the model, chip and system of
the phone, and how and where the process of the page ended, and no addresses of sites. Lyra sends it nowhere: you pick
the app to share it with, and can read it first.

When you search by voice, the speech app of your phone listens and gives Lyra the words. Whether it sends the sound to
its maker is up to that app.

Articles are read aloud by the speech engine of your phone. Lyra picks a voice that works without the
internet where there is one for the language; other voices can send the text to the maker of that engine.

**VPN.** Lyra has no VPN servers of its own: you add a WireGuard file of the VPN service you chose, and that service
then sees which sites you connect to, as your internet provider does without it. The file with its key is kept
encrypted on your phone, and the key to that is in Android's keystore. While the VPN is on, everything that Lyra sends goes through it, also what is in
the table above. Only the notifications of sites reach the phone past it, over the connection of Google Play services.
The other apps on the phone do not use it.

**Another location.** If you have sites told another place, that is made on the phone. Your IP address stays the same
unless the VPN is on.

**Permissions.** Lyra uses your location, camera and microphone only for sites you allow them, the camera
also to read the code when you connect a device for sync (the picture is not kept), and
notifications to show downloads and calls, to say that an update is installed, and for the sites you
allow to show them.

Questions: [Issues](https://github.com/AfterColour/lyra-browser-android/issues).

---

В Lyra нет аккаунтов, телеметрии и рекламы. У проекта нет своих серверов, и он ничего о вас не
собирает. История, закладки, заметки, задачи, настройки и данные сайтов хранятся на вашем телефоне, в собственной
памяти приложения, и не попадают в резервные копии Android. Исключение — синхронизация, если вы её включите (см. таблицу).

Открытые сайты видят то же, что им передаёт любой браузер. Кроме этого, Lyra сама обращается
к таким сервисам:

| Что | Сервис | Что он получает |
|---|---|---|
| Списки фильтров рекламы и трекеров, когда включён блокировщик, примерно раз в четыре дня | `easylist.to`, `easylist-downloads.adblockplus.org` | запрос файла списка |
| Список мошеннических сайтов, раз в день, когда включены предупреждения о них | `phish.co.za` (проект Phishing.Database) | запрос файла со списком; адреса, которые вы открываете, сверяются с ним на телефоне и никуда не отправляются |
| Проверка новой версии Lyra раз в день и её загрузка; это можно отключить в настройках | `raw.githubusercontent.com`, `github.com` | запрос файла |
| Картинка дня, раз в день и только если выбрать её как обои | `www.bing.com` | запрос картинки |
| Расширение, только когда вы нажимаете «Добавить в Lyra» или обновляете его | `clients2.google.com` и `clients2.googleusercontent.com` либо `addons.mozilla.org` | запрос расширения |
| Перевод, только когда вы переводите страницу: она сама и следующие в той же вкладке, пока вы не нажмёте «Показать оригинал» | `translate.googleapis.com` либо, если выбран DeepL, `api-free.deepl.com` или `api.deepl.com` | текст страницы и язык перевода; DeepL получает ещё и введённый вами ключ |
| Синхронизация закладок и открытых вкладок, а также истории, настроек и паролей, если вы их добавите; только если вы её включили | хранилище, которое вы выбрали: ваш сервер по WebDAV (адрес, который вы ввели) или, если Lyra его предлагает, скрытая папка Lyra на вашем Google Диске (`googleapis.com`) | зашифрованные файлы; ключ остаётся на ваших устройствах, поэтому хранилище видит их размер и время, но не содержимое. Сервер получает ещё логин и пароль приложения, которые вы ввели |
| Погода, только если вы поставили её на стартовую страницу и выбрали город; не чаще раза в полчаса, пока страница открыта | `api.open-meteo.com`, `geocoding-api.open-meteo.com` | координаты этого города, а не ваши; название, которое вы вводите, когда ищете город |
| Уведомления сайтов при закрытой Lyra, только от сайтов, которым вы разрешили их показывать и которые об этом попросили; это можно отключить в настройках | Сервисы Google Play на телефоне и `fcm.googleapis.com`, куда их отправляет сайт | что Lyra получает сообщения, их время и размер и открытый ключ сайта; содержимое зашифровано для вашего телефона |

Пароли, которые вы разрешили сохранить, лежат на телефоне в зашифрованном файле, а ключ к нему защищён
хранилищем ключей Android. Они никуда не отправляются, пока вы не включите их синхронизацию (она описана в
таблице), и страница получает пароль, только когда вы его выберете. Если удалить Lyra или её данные, пароли
пропадут, поэтому заранее сохраните их в файл или включите их синхронизацию. Если
в настройках выбрать сервис паролей телефона, формы входа видит он, по своим правилам конфиденциальности.

Расширения делают другие люди. Перед добавлением Lyra показывает, на каких сайтах расширение сможет читать и
изменять страницы и что ещё ему доступно. Как оно этим распорядится, зависит от его автора и его правил
конфиденциальности. В приватных вкладках расширения не работают.

Поисковый запрос уходит выбранной в настройках поисковой системе, когда вы его отправляете.
Подсказки при вводе составляются на самом телефоне. Значки сайтов загружаются с самих сайтов,
как и название с крупным значком, когда вы добавляете сайт на главный экран.

При голосовом поиске вас слушает приложение распознавания речи вашего телефона и передаёт Lyra слова. Отправляет ли оно
звук своему разработчику, зависит от него.

Статьи вслух читает синтезатор речи вашего телефона. Lyra берёт голос, который работает без интернета,
если он есть для этого языка; другие голоса могут отправлять текст разработчику синтезатора.

**VPN.** Своих VPN-серверов у Lyra нет: вы добавляете файл WireGuard того сервиса, который выбрали, и он видит, к каким
сайтам вы подключаетесь, как без VPN это видит ваш провайдер. Файл с ключом хранится на телефоне в зашифрованном виде,
а ключ к нему лежит в хранилище ключей Android. Пока VPN включён, через него идёт всё, что отправляет Lyra, в том числе перечисленное в
таблице. Только уведомления сайтов приходят на телефон мимо него, по соединению Сервисов Google Play. Остальные приложения
телефона им не пользуются.

**Другое местоположение.** Если вы задали для сайтов другое место, его подставляет сам телефон. IP-адрес остаётся прежним,
пока не включён VPN.

**Разрешения.** Местоположение, камеру и микрофон Lyra использует только для сайтов, которым вы их разрешили,
а камеру ещё и чтобы прочитать код при подключении устройства к синхронизации (снимок не сохраняется). Уведомления нужны ей для загрузок, звонков, сообщения об установленном обновлении и для сайтов, которым вы их разрешили.

Вопросы: [Issues](https://github.com/AfterColour/lyra-browser-android/issues).
