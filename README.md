# Lumina plugin

Eén plugin voor Minecraft Lumina (Spigot/Paper/Purpur 1.21.x, getest tegen de 1.21.11 API). Hij bevat:

- **Reisplanner**: een menu zonder typen (de **Journey Planner**, een kompas dat spelers krijgen), plus `/route`, met overstappen, afstand, reistijd, tarief en begeleiding.
- **Netwerkinfo**: `/metro` met lijnen, stations en het dichtstbijzijnde station.
- **LumiCoins**: een eigen munt, los van de economie van de rest van de server.
- **Reizen zonder kaartjes**: poortjes (faregates) die vanzelf opengaan als je ernaartoe loopt, met een tarief op basis van afstand dat bij het uitgaan van je LumiCoins gaat. Plus een Monthly Pass voor onbeperkt reizen.
- **Stadsbanen**: LUPA Builder, Lumina Authority en MRT Staff. Spelers kiezen zelf een baan, melden zich aan of af (beschikbaarheid) en krijgen salaris.
- **Quests**: spelers verdienen LumiCoins met ritten, bezochte stations, afstand en werktijd.
- **Toeristenbelasting**: wie Lumina binnenkomt betaalt 20 LumiCoins (zie *Stadsbelasting*). Elytra's mogen overal weer.
- **Woningen**: appartementen kopen en verkopen met LumiCoins via een menu (geen commando's nodig), met optionele bescherming.
- **Handelshal**: dorpelingen waar elke ruil LumiCoins kost.
- **Community**: fan art (map art) en builds posten, liken en bekijken (`/gallery`).
- **Lumina Sports** (zoals Wii Sports): bowlen, golf, honkbal, tennis en boksen (`/sports`).
- **Parkour**, **dierentuin en kinderboerderij**, **zitten op trappen en halve blokken**, **eigen winkels** met kisten, en **side bases** (plots bij Lumina).
- **Lumina Railway**: eigen treinen in plaats van TrainCarts, gebouwd zoals de MTR mod (rails tussen nodes met vloeiende bochten, perrons, opstelsporen, depots en routes, treinen die zelf rijden), met extra's zoals de Joban Client Mod (PIDS, omroepberichten, perrondeuren). Zie *Lumina Railway*.

## Installeren

1. Download `Lumina.jar` via **Releases** in deze repo (de bovenste, met het label *Latest*). Elke push naar `main` bouwt hem automatisch; daarna houdt de plugin zichzelf up-to-date (zie *Automatisch updaten*).
2. Zet de jar in de map `plugins` van de server en herstart.
3. In `plugins/Lumina/` staan nu `config.yml`, `network.yml` en `messages.yml`.

## Inrichten in-game (als admin)

1. **Lijnen:** pas `network.yml` aan naar je echte lijnen en stations. Gebruik per station het formaat `CODE Naam`, bijvoorbeeld `LM1 Tanjong Gateway`. Heeft een station op twee lijnen dezelfde naam, dan is het een overstapstation. Doe daarna `/lumina reload`.
2. **Stationslocaties:** ga op elk station staan en doe `/lumina setstation LM1`. Daarmee kloppen afstanden, tarieven en `/metro nearest`. Met `/lumina network` zie je welke stations nog geen locatie hebben.
   **Overstapstations:** geef elke lijn zijn eigen perron. Ga op het perron van de Lumina Line staan en doe `/lumina setstation LM2`, dan op het perron van de CrossTown Line `/lumina setstation CT2`. Wie daar overstapt, wordt dan van het ene perron naar het andere geleid (zie *Begeleiding*), afstanden en tarieven rekenen per perron, en een LRT-lijn gebruikt zijn eigen perron om het instappen te herkennen. `/lumina network` laat zien welke overstapperrons nog geen eigen plek hebben. Met de stationsnaam (`/lumina setstation Civic Skyline`) zet je één plek voor het hele station.
3. **Poortjes:** zet een bord naast een hek (fence gate), deur of trapdoor:
   ```
   [Faregate]
   LM1
   in        ← of: out, of leeg laten voor in én uit
   ```
   Spelers klikken op het bord. Het hek gaat dan even open.
   **Moderne poortjes (3D-model):** ga vóór de plek staan waar het poortje moet komen, kijk in de looprichting en doe `/lumina gate place LM1 in` of `/lumina gate place LM1 out`: elk poortje is óf een ingang óf een uitgang, er zijn geen tweerichtingspoortjes. Je staat bij het plaatsen aan de kant waar mensen erin lopen. Het poortje komt in het blok vóór je; die ruimte moet 2 blokken hoog leeg zijn. Zet er meer naast elkaar voor een rij. Het model lijkt op echte MRT-poortjes in Singapore: stalen kasten van 1,4 m, glazen kleppen in het midden die in de kast schuiven, een kaartlezer en schermpje aan elke kant waar je erin mag, LED-balken, en op de kop van de kast een groen vinkje waar je erin mag en een rood kruis waar niet. Mag je erdoor, dan wordt alles groen en gaan de kleppen open, anders wordt alles rood. Er zit geen resourcepack voor nodig. **Het poortje gaat vanzelf open als je ernaartoe loopt**: stap op het blok vóór het poortje en kijk ernaar. Het poortje reageert alleen aan de kant waar je erin loopt (de kant waar jij stond bij het plaatsen). Staat er een verkeerd om, of is er nog een oud tweerichtingspoortje (geplaatst zonder `in`/`out`; `/lumina gate list` markeert ze): ga aan de kant staan waar mensen erin lopen, naast het poortje, en doe `/lumina gate set in` of `/lumina gate set out`. Bukken (sneak) loopt er gewoon langs. **Klikken doet niets**: erheen lopen is de enige manier. Na het doorgaan kun je **10 seconden** geen poortje gebruiken (`faregates.cooldown-seconds`); wie achter je loopt kan wel meteen door. Weghalen: `/lumina gate remove` (dichtstbijzijnde), overzicht: `/lumina gate list`, na een update van het model: `/lumina gate rebuild`.

   **Eenrichtingspoortjes en niet de verkeerde kant op:** elk poortje heeft alleen een kaartlezer en een groen vinkje aan de kant waar je erin loopt, en een rood kruis aan de andere kant. Bestaande poortjes worden vanzelf opnieuw gebouwd met het nieuwe model zodra hun chunk geladen is (zelfde plek, station en richting). Niemand komt er de verkeerde kant door: wie door een baan loopt terwijl die dicht is, of tegen de richting in van wie hem opende, wordt teruggezet (ook bij lag of duwen), en enderpearls en chorus fruit over een baan heen worden geannuleerd. Dit geldt ook voor de oude bordpoortjes (hekken en deuren) zolang ze open staan. Spectators en spelers met `lumina.gate.bypass` (standaard niemand, ook ops niet) mogen er wel door.

   **Steeds poortjes overslaan:** de boete voor een reis zonder in- of uitchecken (6 LC) wordt na 10 keer **200 LC** per keer (`fares.abuse` in `config.yml`). `/lumina trips <speler>` toont hoe vaak iemand beboet is, `/lumina trips <speler> forgive` zet het terug op 0.
4. **Woningen:** ga in de ene hoek staan en doe `/lumina pos1`, dan in de andere hoek `/lumina pos2`. Doe daarna `/lumina property create LM-A01 250 Virelia` (id, prijs, wijk). Zet een bord met `[Apartment]` en het id (`LM-A01`) op regel 2 bij de deur, en een `[Apartments]`-bord in het woningbureau (zie *Woningen zonder commando's*).

## Lumina Railway (treinen zoals de MTR mod)

Lumina rijdt zijn eigen treinen, zonder TrainCarts. Het werkt zoals de MTR mod, maar spelers hebben **geen mod nodig**:

- **Rijden op echte tijd.** Treinen zijn gegevens (route, plek, snelheid) die op de klok rijden, zoals de Transport Simulation Core van MTR 4. Op 10 TPS rijden ze dus even snel als op 20 TPS.
- **Eigen rails.** Treinen rijden over de rails van de railway zelf (nodes met bochten ertussen, zoals MTR), nooit over gewone rails. De railway tekent die rails ook zelf: stukjes spoor van ongeveer een blok, gedraaid met elke bocht en helling. Gewone rails zijn dus niet meer nodig.
- **Alleen op het scherm.** Treinen, rails, perrondeuren (ook de onzichtbare barrières erachter) en PIDS worden met pakketjes getekend voor spelers in de buurt (PacketEvents zit in `Lumina.jar`, je hoeft niets te installeren). Ze bestaan niet in de wereld: niet in chunks, niet in de entity-telling van de lagzoeker. Alle modellen van een rijtuig rijden mee op één onzichtbare drager, dus op recht spoor kost een rijtuig één pakketje per tick.
- **Instappen zoals in MTR.** Loop door de open deuren naar binnen en je bent aan boord. Met WASD loop je door de trein (ook door de loopbrug naar het volgende rijtuig), en je stapt uit door via de open deuren naar buiten te lopen (of: bukken ingedrukt houden op een station). Geen commando's, geen stoelen. Onder water zit je op een onzichtbare zitplaats die met de trein en met je stappen meebeweegt; andere spelers zien je daardoor zittend.
- **Rijden als een echte metro.** Tractie en remmen bouwen geleidelijk op en af (*brake blending*, 0,8 m/s³), dus geen schok van vol gas naar vol remmen; het remmen begint daarom iets eerder. Onder de 9 km/h laat de trein de remmen langzaam los (*flare-out*, tot 0,3 m/s²), zodat hij zacht op zijn stopplek uitrolt. Instelbaar in het spel: `/railway` → *Settings* (ook optrekken, remmen en topsnelheid).
- **Afstand houden (CBTC).** Een trein rijdt nooit verder dan de achterkant van de trein voor hem min een marge, en wissels worden gereserveerd zodat twee treinen elkaar daar niet kunnen raken.

### Inrichten

1. **Rail Connector** (`/railway tool`): rechtsklik twee plekken en er komt een rail tussen, die zelf buigt naar de richting waarin je keek bij elke plek (zoals de rail nodes van MTR). Blijf klikken om de lijn door te trekken. Bukken + rechtsklik: modus en snelheid. Linksklik: opnieuw beginnen. Met de connector in je hand zie je ook de nodes en het soort rail als deeltjes (wit spoor, blauw perron, oranje opstelspoor, rood vernietigspoor).
2. **Snelkoppeling voor de oude TrainCarts-lijnen:** modus *Copy old track*, klik op een gewone rail. Langs dat hele oude spoor worden railway-rails gelegd; de zigzag van diagonalen wordt recht getrokken en elke bocht wordt een vloeiende boog. Daarna doen de oude rails niets meer en kun je ze weghalen. Je kunt dit ook overslaan en alles met de hand leggen.
3. **Perrons:** modus *Platform*, klik op beide uiteinden van het perron op het spoor. Kies het station (de codes uit `network.yml`); de kant van het perron wordt vanzelf herkend. Treinen stoppen precies in het midden van het perron. Na de eerste klik zie je onderin het scherm hoe lang het perron wordt tot waar je kijkt (groen zodra er een hele trein in past, een T251 is 50 m); met de connector in *Rail*-modus zie je zo ook de afstand vanaf de gekozen node. De twee uiteinden mogen op verschillende stukken van hetzelfde spoor liggen (in delen gelegd, of met nodes ertussen, zonder wissel): die stukken worden eerst één rail, als dat zonder knik kan. **Opstelsporen:** modus *Siding*, hetzelfde, en kies het depot.
4. **Routes:** `/railway` → *Routes* → *New route*: kies de lijn en *Fill in from the line* (rechtsklik voor de andere richting). Maak er twee, één per richting.
5. **Depots:** *Depots* → *New depot*: voeg de routes en opstelsporen toe, stel in hoe vaak er een trein gaat, en klik *Put trains in the sidings*. Klaar: de treinen rijden vanzelf. Met *Keep running the routes* aan rijden ze rond zoals in MTR; uit gaan ze na elke ronde terug naar het depot.
   **Nieuwe treinen in plaats van vaste treinen:** zet *Trains* op *new ones every headway*. Dan start er elke headway voor elke route van het depot een nieuwe trein vanaf een opstelspoor van het depot (zet er een aan het begin van elke route), die de route één keer rijdt en daarna verdwijnt op een **vernietigspoor** (modus *Destroy track*, net als een perron aanwijzen) na de laatste halte, zodra de hele trein erop staat. Zo werkt elke headway (bijvoorbeeld elke 50 seconden), hoeveel opstelsporen je ook hebt. De PIDS tellen ook de treinen mee die nog gemaakt moeten worden.
6. **Perrondeuren (PSD):** *Platforms* → een perron → *Platform screen doors* aan (rechtsklik wisselt naar de halfhoge APG-poortjes). De Audia-modellen uit het Lumissentials-pack komen precies bij elke treindeur te staan en gaan open en dicht met de deuren van de trein; de lichtstrips worden groen als ze open zijn en knipperen rood bij het sluiten. Onzichtbare barrières (2 hoog, alleen op plekken waar lucht is) houden mensen van het spoor: in de glazen delen altijd, in de deuropeningen zolang ze dicht zijn. Ook die bestaan alleen op het scherm van spelers in de buurt; er wordt niets in de wereld geplaatst. De oude PSD-karren van TrainCarts kun je weghalen.
7. **PIDS:** Rail Connector in modus *PIDS board*, klik op de zijkant van een blok (een muur). Het bord komt daar, in de stijl van de schermen in de trein: het station en de klok in een balk in de kleur van de lijn, daaronder de volgende treinen met een lijn-pil, bestemming en minuten, live. Een nieuw bord toont het dichtstbijzijnde perron (één richting, met "Platform A · To Bukit Simei" onder de naam); in het menu dat opengaat (later: `/railway` → *PIDS boards*) kies je een ander perron of het hele station, hoeveel treinen en hoe breed. Met een commando kan het ook: `/railway pids add` (dichtstbijzijnde perron) of `/railway pids add LM2` (hele station). Weghalen: in het menu (shift-klik), of `/railway pids remove`.

### Wat spelers zien en horen

- In de trein: een balk bovenin met het volgende station ("Next station", "Arriving at", "This train terminates here"). Wie door de reisplanner wordt begeleid, houdt alleen de balk van de begeleiding.
- De omroepberichten uit het resourcepack, op het juiste moment: `lumina:next{n}` na vertrek, `lumina:arrive{n}` vlak voor een station, `lumina:end{n}` vlak voor het eindpunt, `lumina:doors` als de deuren gaan sluiten (3 s waarschuwing, dan 3 s sluiten, zoals de T251-animaties). Te horen in de trein; alleen "deuren sluiten" ook tot 16 blokken eromheen (`heard-outside`). "Next station" klinkt 4 seconden na vertrek en "arriving" 2 seconden nadat de trein gaat binnenkomen (`next-delay`, `arriving-delay`). Instellen per lijn in `railway.yml` onder `announcements`.
- De T251 is overgenomen uit `smrt_t251_5car` (5 rijtuigen van 9,5 blok, draaistellen 5,5 uit elkaar, de achterste cabine omgedraaid): koplampen voorop en achterlichten achterop (ook na kopmaken), deuren die 0,8125 schuiven, deurlampjes die knipperen bij het sluiten, de deurindicatoren en de DRMD-schermen (volgend station, aankomst, deuren open aan welke kant, deuren sluiten, niet in dienst). Draaistellen draaien mee met het spoor onder ze.
- **Wuhan-treinen:** naast de T251 zijn er twee treinen uit lanoel's Wuhan Rail Transit-pack (MTR mod), omgezet naar Lumina: `e11s` (Wuhan E11, lijn 5, zonder bestuurder) en `l11s` (lijn 11 zonder bestuurder, met de voorkant van de E11), elk 3 korte rijtuigen met 2 deuren per kant (op ±2,5 blok, net als de T251, dus dezelfde perrondeuren passen). De modellen zitten in **Lumissentials v24.18** of nieuwer (namespace `lumina_wuhan`). Kies ze per depot in `/railway` → *Depots*, of als standaard met `default-train` in `railway.yml`. Koplampen, achterlichten, deurlampjes en een verre weergave (een doos met foto's van het rijtuig, verder dan `detail-distance`) werken zoals bij de T251. De deuren gaan in 3 s open en dicht. De E11 heeft **schuif-zwenkdeuren** (plug doors), net als in MTR: elke deurvleugel komt eerst een stukje (0,066 blok) uit de wand en schuift dan opzij; bij het sluiten andersom (`door-plug` en `door-plug-at` in `railway.yml`, ook te gebruiken voor andere treinen). Lijn 11 heeft gewone schuifdeuren. Ze hebben dezelfde lampen en schermen als de T251: de live DRMD-schermen boven elke deur (stations, codes en overstappen uit network.yml, met de "Doors Closing"-balken), de deurlampen van de T251 (een groene strip langs beide kanten van elke deur, op de deurstijl, zolang die open is, rood knipperend als hij sluit) (5 s waarschuwing + 3 s sluiten), en koplampen/achterlichten. Nodig: Lumissentials v24.18 of nieuwer. Let op: deze modellen zijn veel gedetailleerder dan de T251 (zo'n 13.000-35.000 vlakken per rijtuig, de T251 ongeveer 1.300), dus binnen `detail-distance` kosten ze meer FPS.
- `/route` toont per stuk van de reis wanneer de volgende trein gaat ("Next train: 3 min").

### Commando's (staff, `lumina.admin.rail`)

| Commando | Wat het doet |
|---|---|
| `/railway` | Het Railway Dashboard (perrons, routes, depots, treinen) |
| `/railway tool` | De Rail Connector |
| `/railway status` | Hoeveel spoor, perrons, routes en treinen er zijn, en of depots een probleem hebben |
| `/railway trains` | Elke trein: rijdend of op een station, volgende halte, snelheid, deuren |
| `/railway pids add [station] [regels] [grootte]` / `remove` / `list` | PIDS-borden |
| `/railway rename depot\|route <id> <naam>` | Eigen naam geven |
| `/railway destination <route-id> [tekst]` | Wat PIDS en de trein als bestemming tonen (leeg = laatste station) |
| `/railway deploy\|clear <depot-id\|all>` | Treinen in de opstelsporen zetten of weghalen |
| `/railway reload` / `save` | `railway.yml` opnieuw lezen / alles nu opslaan |

Bestanden: `railway.yml` (instellingen, hoe de rails eruitzien en de treintypes, met de T251), `railway-data.yml` (wat er gebouwd is) en `railway-pids.yml`.

## Commando's

| Commando | Wat het doet |
|---|---|
| `/lumina` | Je overzicht (wallet, Monthly Pass, baan, ritten) + hulp |
| `/route <van> <naar>` of `/route <naar>` | Reis plannen naar een station of een plaats (zonder "van" start je bij het dichtstbijzijnde station) |
| `/metro lines \| line <code> \| station <naam> \| places \| nearest` | Netwerkinfo |
| `/lumicoins` · `pay` · `top` | Wallet, betalen, ranglijst |
| `/travel [info] \| history \| pass [buy\|stop\|renew]` | Je LumiCoins, of je binnen de poortjes bent, je laatste ritten en de Monthly Pass (ook `/luminacard`, `/card`) |
| `/luminajob list \| join \| leave \| duty \| who \| info` | Stadsbanen |
| `/luminajob request <baan> <wat je nodig hebt> \| requests \| accept [id] \| done [id] \| drop \| cancel [id]` | Klussen aanvragen en aannemen |
| `/lquests` | Quests en voortgang |
| `/property` | Woningenmenu (ook: `list \| info \| buy \| sell \| mine \| trust \| untrust`) |

Admin: `/lumina reload | network | setstation | pos1 … pos20 | pos [done|clear] | city set|show | district … | property … | trader <prijs> [naam] \| remove \| info | trips <speler> [reset] | lag … (ook `lag datapacks`) | job | questreset` en `/lumicoins give|take|set`. Alle admin-rechten zitten onder `lumina.admin` (standaard alleen voor ops).

**Banen met permissie:** Lumina Authority vraagt standaard `lumina.job.authority`. Geef die permissie aan wie het mag worden, of maak `permission: ""` leeg in `config.yml`.

## Goed om te weten

- **Tarief:** een starttarief, plus een vast bedrag per afgelegde stap van een aantal blokken, begrensd tussen min en max (zie `fares` in `config.yml`). Standaard: LC 1,60, plus LC 1,00 per 150 blokken, maximaal LC 6,00 (0–149 blokken LC 1,60, 150–299 LC 2,60, 300–449 LC 3,60 enz.). In-game bekijken met `/lumina fares`, aanpassen met bijv. `/lumina fares set per-step 1` of `/lumina fares set step-blocks 150`. De afstand is de kortste route over het netwerk. Overstappen binnen de poortjes is gratis.
- **Nieuwe teksten na een update:** bovenin `messages.yml` staat `version:`. Heeft de plugin nieuwere teksten, dan wordt jouw oude bestand bewaard als `messages-old.yml` en komen de nieuwe teksten ervoor in de plaats. Zo blijven er geen oude teksten (zoals over kaarten) hangen.
- **Geen kaartjes:** er valt niets te kopen of op te waarderen. Bij het **uitgaan** door een poortje gaat het tarief van je LumiCoins (overstappen binnen de poortjes is gratis). Om naar binnen te gaan heb je minstens `fares.min-value-to-enter` nodig (LC 1,60). Is de rit duurder dan wat je hebt, dan mag je er toch uit en komen je LumiCoins onder nul; dan moet je eerst weer verdienen voor je volgende rit. Zo komt niemand vast te zitten. `/travel` toont je ritten.
- **Een poortje overgeslagen?** Ga je naar binnen terwijl je nog binnen was, of naar buiten zonder dat je binnen bent gegaan (achter iemand aan gelopen), dan betaal je het `incomplete-trip-fare` (LC 6,00). Wie binnen 5 minuten bij hetzelfde station weer naar buiten gaat, betaalt niets. Staat iemand vast binnen? `/lumina trips <speler> reset`.
- **Van kaarten naar LumiCoins:** bij de eerste start van deze versie gaat het tegoed van elke oude Lumina Card naar de LumiCoins van de eigenaar (in `transactions.log`), en `cards.yml` wordt `cards-migrated.yml`. Oude kaartitems verdwijnen bij het inloggen, met een bericht hoeveel er is overgezet. Geplaatste kaartautomaten verdwijnen vanzelf zodra hun chunk laadt; oude `[Top Up]`- en `[Card Machine]`-borden doen niets meer.
- **Gratis reizen voor banen, alleen als de klus echt af is.** Iemand vraagt hulp met `/luminajob request mrt-staff lift kapot bij LM3`. Wie on duty is in die baan, neemt de klus aan met `/luminajob accept <id>`. Banen met `free-travel` (MRT Staff, Lumina Authority) komen daarna gratis door de poortjes, maar de ritprijzen worden bijgehouden. Ze vervallen pas als de aanvrager met `/luminajob done` bevestigt dat de klus af is; dan is ook de rit terug gratis (binnen 30 min). Bij `drop`, ontslag of als de tijd om is (60 min), wordt de bijgehouden ritprijs alsnog van je LumiCoins afgeschreven. Annuleert de aanvrager, dan betaalt de werker niets.
- **Salaris:** je verdient alleen tijdens actieve tijd on duty. Wie 5 minuten niet beweegt, verdient tijdelijk niets.
- **Bescherming van woningen** kan uit met `property.protection: false` als een andere plugin dat al regelt.
- **Andere plugins** kunnen luisteren naar `nl.jamie1408g.lumina.api.TripCompletedEvent`.
- **Teksten** staan in `messages.yml` (Engels). Je kunt ze vrij vertalen of aanpassen.

## Journey Planner (zonder typen)

Spelers hoeven niets in de chat te typen om een reis te plannen:

- **Het Journey Planner-item:** een kompas dat iedereen krijgt de eerste keer dat hij in Lumina komt, met een titel in beeld (*Journey Planner – You got a route planner!*), een geluidje en een bericht in de chat met een knop om hem meteen te openen (na de rondleiding, als die loopt). **Rechtsklik** opent een menu: *Where do you want to go?* met alle plaatsen (kaarten) en stations (betonblokken in de kleur van de lijn, met lijnen, codes, info, waarvoor je er uitstapt en de afstand). Klik op je bestemming en de reis wordt gepland vanaf het dichtstbijzijnde station; de balk bovenin en de kompasnaald begeleiden je bij elke stap (zie *Begeleiding*). Bovenaan kies je eventueel een ander vertrekstation, onderaan filter je op *Places* of op een lijn.
- **Borden op stations:** `[Journey Planner]` op regel 1 en eventueel een stationscode op regel 2 (dan begint de reis daar). Klikken opent het menu, en wie geen kompas meer heeft, krijgt er een.
- **Knop in de chat:** na *Welcome to Lumina* staat een klikbare **[Plan a journey]**.
- `/route` zonder iets erachter opent ook het menu; `/lumina planner` geeft het kompas opnieuw.
- Instellingen: `planner.give-item` en `planner.item` (standaard `COMPASS`) in `config.yml`.

## Plaatsen in de reisplanner

Naast stations kun je ook naar een **plaats** reizen: een bestemming die zelf geen station is, zoals Awards Center of Skyline Plaza. Elke plaats hoort bij het station waar je ervoor uitstapt.

- **Toevoegen (in-game):** `/lumina place add LM3 Awards Center` (station, dan de naam van de plaats). Ligt een plaats bij meer stations, voer het dan nog een keer uit met het andere station; de planner kiest dan de beste reis.
- **Locatie (voor de begeleiding):** ga op de plek zelf staan en doe `/lumina place here Awards Center`. `/lumina place list` laat zien welke plaatsen nog geen locatie hebben.
- **Uitgangen en ingangen (alleen MRT):** twee losse dingen, elk met een eigen plek.
  - **Uitgangen** liggen op perronniveau: `/lumina exit add LM3 A` (station, dan de naam: `A`, `B`, `2`, ...) waar je staat. Koppel er een plaats aan met `/lumina exit link LM3 A Awards Center`: wie naar Awards Center reist, krijgt na het uitstappen *Exit A* te zien (gele trail, gele ring, balk en kompas; bij "Get off here" staat al *then Exit A*). Bij de uitgang zegt de balk *Tap out at the gates*, en na het uitchecken wordt Awards Center aangewezen. Koppel een uitgang aan een **lijn** voor overstappen: `/lumina exit link LM2 B CTL`, dan gaat wie op Civic Skyline overstapt naar de CrossTown Line eerst via Exit B naar het perron.
  - **Ingangen** liggen op straatniveau: `/lumina entrance add LM1 A`. Begin je een reis van buiten het station, dan word je eerst naar een ingang gestuurd (*Enter Tanjong Gateway at Entrance A*), na inchecken (of bij de ingang) naar het perron. Dat is de dichtstbijzijnde ingang, of met `/lumina entrance link LM1 B The Gateway` de ingang die bij de plaats hoort waar je vertrekt. Ben je al ingecheckt of al in het station (dichter bij het perron dan bij een ingang), dan ga je meteen naar het perron.
  - Alleen voor MRT-lijnen: op een LRT-lijn worden ze niet gebruikt. Per station leidt een plaats (of lijn) naar één uitgang en hoort een plaats bij één ingang.
  - Wat nog ontbreekt: `/lumina exit missing` (MRT-stations zonder uitgangen en plaatsen zonder gekoppelde uitgang) en `/lumina entrance missing` (MRT-stations zonder ingangen). Onder `list` staat ook hoeveel er nog ontbreken.
  - Beheren: `list [station]`, `unlink`, `remove <station> <naam>` (voor `exit` en `entrance`); nog een keer `add` verplaatst hem. Ze staan in `network.yml` onder `exits:` en `entrances:`, in de reistekst (*Enter … at Entrance B*, *via Exit B*, *Take Exit A for …*) en bij `/metro station`.
- **Beheren:** `/lumina place list` en `/lumina place remove Awards Center`. Een plaats mag niet dezelfde naam hebben als een station en geen punt (`.`) bevatten.
- **Spelers:** `/route Awards Center` (vanaf het dichtstbijzijnde station) of `/route Tanjong Gateway Awards Center`. Onderaan de reis staat dan *Alight at Bukit Simei for Awards Center*. Begin je bij een plaats, dan staat er bij welk station je instapt. `/metro places` toont alle plaatsen, `/metro station Bukit Simei` laat zien voor welke plaatsen je daar uitstapt.
- **In het bestand:** de plaatsen staan in `network.yml` onder `places:`:
  ```yaml
  places:
    "Awards Center": "Bukit Simei"
    "Expo Hall": ["Expo Town", "Vivora"]
  ```
  Na het aanpassen met de hand: `/lumina reload`. Met `/lumina place` hoeft dat niet.

### Begeleiding (elke stap)

Elke geplande reis (via het kompas-menu of `/route`) wordt stap voor stap begeleid, met de balk bovenin, en de **naald van het kompas** (de Journey Planner) wijst steeds naar de volgende plek:

1. **Naar het perron:** *➜ Tanjong Gateway · Lumina Line platform 120 m ↗*, met een groen spoor van deeltjes op de grond en een lichtzuil op het perron (het `setstation`-punt van die lijn). Op het perron (binnen `guide.platform-radius`, standaard 12 blokken) verschijnt de lijn in beeld met *Board towards Bukit Simei*. Stap je al eerder in de trein bij dat station, dan gaat het ook gewoon door.
2. **Instappen en rijden:** in de chat *Board the Lumina Line towards Bukit Simei. Get off at Civic Skyline, 3 stops from here.* Tijdens de rit telt de balk de haltes af (*… get off at Civic Skyline, 2 stops to go*); bij de laatste halte wordt hij geel (*Next stop: Civic Skyline – get off there*), en als de trein dat station binnenrijdt rood, met **Get off here** groot in beeld en een belletje.
3. **Overstappen:** na het uitstappen wordt het perron van de volgende lijn uitgelicht (*Change to CrossTown Line towards Vivora*, afstand, pijl, spoor, lichtzuil), en daarna weer stap 2. Daarvoor heeft elke lijn een eigen perronplek nodig (`/lumina setstation CT2`); zonder plek krijg je alleen de melding waar je naartoe moet.
4. **Aankomst:** is de bestemming een station, dan verschijnt de naam in beeld met *You've arrived*. Is het een plaats met een locatie, dan word je er nog naartoe geleid (balk met afstand en pijl, spoor, lichtzuil) tot je binnen `guide.arrive-radius` bent.

Uitstappen wordt herkend als je de trein verlaat binnen `guide.station-radius` blokken van het `setstation`-punt, of als je daar uitcheckt bij de poortjes. Sta je al op het goede station, dan begint het meteen bij de plaats. `/route stop` stopt de begeleiding en zet het kompas weer normaal; na 45 minuten (rit of op weg naar het eerste station) of 10 minuten (overstap of laatste stuk lopen) stopt hij vanzelf. Instellingen staan in `config.yml` onder `guide:` (`point-compass: false` laat het kompas met rust).

**Kompas kwijt na doodgaan?** Kan niet meer: het kompas valt niet op de grond als je doodgaat en zit na het respawnen gewoon weer in je inventaris.

**Xaero's Minimap:** spelers met Xaero's Minimap/World Map doen één keer `/route xaero`. Op weg naar een plaats krijgen ze dan ook een waypoint in de chat in het deelformaat van Xaero (`xaero-waypoint:…`), waar ze op *[Add]* klikken; dan staat de bestemming op de minimap, de wereldkaart en als baken in de wereld. Het staat standaard uit, omdat spelers zonder de mod alleen een onleesbare regel zouden zien. Uitzetten: `/route xaero off`.

## Monthly Pass

Een abonnement van **LC 100 per 30 dagen** voor onbeperkt reizen met MRT en LRT: bij de poortjes en in de LRT betaal je niets, en in je reisgeschiedenis staat *Monthly Pass*. Kopen met `/travel pass buy`. De pass verlengt zichzelf van je LumiCoins als hij afloopt (alleen als je online bent, dus je betaalt niet voor maanden dat je niet speelt); uitzetten met `/travel pass stop`, weer aan met `/travel pass renew`. Is er niet genoeg LumiCoins, dan stopt de pass gewoon. Prijs en duur: `pass:` in `config.yml`.

## Lagzoeker (`/lumina lag`)

Zoekt op de **hele server** (alle werelden) waar lag vandaan komt. De plugin meet zelf elke tick (en leest op Paper ook de MSPT) en telt per chunk wat er gebeurt: redstone, zuigers, stromend water en lava, mobs die spawnen, gedropte items, explosies, nieuw gegenereerde chunks, en elke 10 seconden de mobs, items op de grond, minecarts/boten en andere entities. Daaruit krijgt elke chunk een score.

- **Lagrapport (geen chatmelding):** zakt de TPS onder de 18, of duurt één tick 250 ms of langer, dan komen de 5 drukste plekken in `plugins/Lumina/lag.log` (met hoppers, block entities, wie er in de buurt was en wat datapacks kosten). Er komt geen melding in de chat; bekijk ze met `/lumina lag history`.
- `/lumina lag` — TPS nu / 10 s / 1 min, MSPT, de langste tick, geladen chunks en entities, en de 5 drukste plekken van het laatste venster. **Klik op een regel om erheen te teleporteren.**
- `/lumina lag scan` — volledige scan van elke geladen chunk (entities, hoppers, block entities en de activiteit tot nu toe), top 10.
- `/lumina lag history` — de laatste meldingen; `/lumina lag tp <n>` teleporteert naar plek n.
- `/lumina lag alerts off|on` — meldingen van de datapack-bewaker (als die aan staat) voor jezelf uit of aan.
- Instellingen in `config.yml` onder `lag:` (grens, spike, venster).

De eerste minuut na het opstarten telt niet mee (dan is het altijd traag). De plugin kan niet per chunk meten hoeveel tijd iets kost, dus de score wijst de **waarschijnlijkste oorzaak** aan. Staat er bij een melding geen enkele chunk uit, dan ligt het waarschijnlijk aan een plugin, het opslaan van de wereld of de server zelf; profileer dan met [spark](https://spark.lucko.me/) (`/spark profiler`). Bewust niet geteld: block physics en hopper-verplaatsingen, omdat Paper die events overslaat als niemand luistert en meeluisteren zelf lag zou geven (hoppers worden daarom geteld in plaats van gevolgd).

### Treinen op echte snelheid (`/lumina trains`)

TrainCarts beweegt treinen elke tick een stukje, dus op 10 TPS rijden ze op halve snelheid. TrainCarts heeft daar zelf een oplossing voor, *realtime physics* (`/train realtime`): de trein rijdt zo ver als de tijd die echt verstreken is, in kleine stapjes, zodat hij nog steeds elk bord passeert en op de juiste plek stopt. Wachttijden op stations tellen in TrainCarts al echte seconden. Het staat standaard uit, per trein.

- Lumina zet het elke seconde aan voor **elke trein binnen de stadsgrens** (`trains.scope: all` = alle treinen op de server). Werkt tot 4 TPS (de grens van TrainCarts).
- Lumina zet het alleen aan bij treinen waar het uit stond, en zet het bij díe treinen weer uit als ze de stad verlaten, als je het uitzet (`trains.realtime: false`) of als Lumina stopt. Treinen van andere steden blijven dus zoals ze waren.
- `/lumina trains` — hoeveel treinen in realtime rijden en hoeveel sneller per tick ze nu bewegen.

### Datapacks (`/lumina lag datapacks`)

Datapacks zijn vaak de grootste lagbron: tick-functies die door alle entities zoeken (`@e`) of NBT vergelijken, draaien 20 keer per seconde, voor elke speler. Lumina meet daarom van **elke datapack** hoeveel tijd zijn functies in `#minecraft:tick` per tick kosten. De server voert alle functies nog steeds zelf uit, in dezelfde volgorde; Lumina kijkt alleen mee hoe lang elke functie duurt.

- `/lumina lag datapacks` — per datapack (namespace) de ms per tick, uit welk zip-bestand hij komt, de duurste functie, en of hij afgeremd is. `/lumina lag` toont het totaal ook.
- **Bewaker (standaard UIT):** alleen meten verandert niets; elke datapack (ook powers) draait gewoon elke tick. Zet je `lag.datapacks.guard: true`, dan geldt: haalt de server de 45 ms per tick niet meer (onder ~20 TPS), dan laat Lumina de duurste datapack zijn tick-functies om de 2 ticks draaien in plaats van elke tick, en als dat niet genoeg is om de 3 (`max-interval`). Eén stap per 5 seconden; zodra de server het weer bijhoudt (onder 35 ms) gaat het stap voor stap terug naar elke tick. Staff krijgt een melding en het komt in `lag.log`. Een server op 10 TPS laat *alles* op halve snelheid lopen; zo wordt alleen de datapack die de lag veroorzaakt afgeremd, en niet trager dan hij bij die TPS al liep.
- Er wordt **niets aangepast** aan datapack-bestanden, werelden of andere plugins. Stopt Lumina, dan krijgt de server zijn eigen lijst terug en draait alles weer elke tick.
- `/lumina lag datapacks normal <naam>` — die datapack draait weer elke tick en wordt niet meer afgeremd tot de server herstart. Voor altijd: zet de naam in `lag.datapacks.never-slow-down`.
- `/lumina lag datapacks reset` — alles weer elke tick; `/lumina lag datapacks guard off|on` — de bewaker uit of aan tot een herstart.
- Instellingen in `config.yml` onder `lag.datapacks:`.

Niet meegeteld (kan Lumina niet zien): functies die met `/schedule` gestart worden en advancements die elke tick iets testen. Die laat spark wel zien.

## Zelf bouwen

```
mvn package
```
Daarna staat de jar in `target/Lumina.jar`. Je hebt Java 21 nodig.

## Wetten, stadsgrens en wijken

- **Wetten:** `/lulaws` opent het wetboek van Lumina als boek op je scherm (er komt niets in je inventaris). `/lulaws griefing` zoekt één overtreding op in de chat. De tekst staat in `laws.yml`; pas die aan en doe `/lumina reload`.
- **Stadsgrens (tot 20 punten):** loop langs de rand van Lumina en ga op de hoeken staan, op volgorde rondom (met de klok mee of tegen de klok in): `/lumina pos1`, `/lumina pos2`, `/lumina pos3`, … tot `/lumina pos20`. Doe daarna **`/lumina pos done`** (of `/lumina city set`). De punten die je hebt gezet worden op nummervolgorde met rechte lijnen verbonden (de laatste weer terug naar de eerste); **een paar overslaan mag**: ontbrekende nummers worden gewoon overgeslagen, zolang er minstens 3 punten zijn. Zo kan de grens elke vorm hebben, ook met hoeken naar binnen. Hoogte maakt niet uit, en een blok precies op de lijn telt als binnen. Wie Lumina binnenloopt, ziet "Welcome to Lumina" en daarna elke keer een korte regel dat `/lulaws` de wetten opent. Bij vertrek staat "Leaving Lumina" in de actiebalk.
  - De punten (`/lumina pos1` … `pos20`) blijven bewaard na een herstart (in `positions.yml`), net als de grens zelf (`areas.yml`), de stationslocaties en de poortjes.
  - **Controleren:** `/lumina city show` laat de grens 20 seconden zien met deeltjes (alleen voor jou): een stippellijn langs de randen binnen 48 blokken en een lichtzuil op elk punt. `/lumina city` toont de punten en de oppervlakte, `/lumina pos` laat zien welke punten je hebt gezet, `/lumina pos clear` wist ze.
  - **Foutje?** Kruisen twee lijnen elkaar (punten niet op volgorde gezet), staan twee punten op dezelfde plek of liggen alle punten op één rechte lijn, dan zegt `/lumina pos done` wat er mis is (met de pos-nummers) en verandert er niets.
  - Zet je alleen `pos1` en `pos2`, dan wordt het net als vroeger een rechthoek. Een bestaande rechthoekige grens in `areas.yml` blijft gewoon werken.
  - In `areas.yml` staan de punten als `x z`:
    ```yaml
    city:
      world: world
      points:
      - 120 -340
      - 480 -300
      - 520 60
      - 300 260
      - -40 220
      - -90 -120
    ```
    Met de hand mag je er ook meer (of minder, minimaal 3) zetten; doe daarna `/lumina reload`.
- **Wijken:** zelfde hoeken, dan `/lumina district add Civic Skyline`. De naam verschijnt in de actiebalk zodra je de wijk inloopt; een kleine wijk binnen een grotere wint. `/lumina district list` en `/lumina district remove <naam>` voor beheer. Spelers zien met `/lumina where` waar ze zijn.
- Teksten staan in `messages.yml` onder `city:`, instellingen in `config.yml` onder `city:`.

## Stadsbelasting

Elke keer dat iemand Lumina binnenkomt (over de stadsgrens: lopend, vliegend, met de trein of door te teleporteren) gaat er **20 LumiCoins** van zijn portemonnee. Binnen 10 minuten na betalen weer binnenkomen is gratis, zodat langs de grens lopen of even naar buiten stappen niet dubbel kost. Inloggen terwijl je al in Lumina staat telt niet als binnenkomen. Heeft iemand te weinig, dan gaat het er toch af en komt zijn portemonnee onder nul (terugverdienen met banen en quests). Creative, spectator en spelers met `lumina.tax.free` betalen niet.

In het spel aan te passen: `/lumina tax` (status), `/lumina tax 25` (bedrag), `/lumina tax off` / `on`, `/lumina tax grace 5` (gratis-terugkomtijd in minuten).

**Elytra's:** de regel dat een elytra in Lumina alleen bij een launch spot openging is weg; elytra's werken overal weer. Snelheidspowers werken in Lumina nog steeds niet en de MRT blijft gratis. Launch spots bestaan nog in `/lumina transport spot list`, maar doen niets meer.
## Woningen zonder commando's

Spelers hoeven niets te typen om een woning te vinden en te kopen:

- **`[Apartments]`-bord** (bijv. in een woningbureau of bij een station): rechtsklik opent het woningenmenu met alles wat te koop is: wijk, grootte, prijs, waar het ligt en het dichtstbijzijnde MRT-station. Klik er een aan voor de eigen pagina met **Kopen** en **Wijs me de weg** (coördinaten, richting en station; het kompas wijst erheen).
- **`[Apartment]`-bord** met het id op regel 2, bij de deur van een woning: toont de prijs of de eigenaar (werkt zichzelf bij als iemand koopt of verkoopt) en opent de pagina van die woning.
- **Jouw woningen** (tab in het menu): de weg ernaartoe, wie er mag bouwen, en terugverkopen aan de stad (met bevestiging).
- `/property` zonder iets erachter opent hetzelfde menu.

Alleen staf (`lumina.admin.signs`) kan deze borden maken. Vrienden toevoegen gaat nog met `/property trust <naam>` (het menu legt uit hoe), omdat je daar een naam voor moet typen.

## Handelshal

Dorpelingen waar spelers LumiCoins voor betalen om mee te handelen. Kijk als staf naar een dorpeling en doe `/lumina trader <prijs> [naam]`, bijv. `/lumina trader 5` of `/lumina trader 5 &bBibliothecaris`. Elke ruil met die dorpeling kost dan 5 LumiCoins, bovenop zijn eigen prijs in emeralds. Spelers zien de prijs als ze het handelsscherm openen en na elke ruil hun saldo; zonder genoeg LumiCoins gaat de ruil niet door. Shift-klikken (veel ruilen tegelijk) kan niet bij deze dorpelingen: één ruil per klik, zodat elke ruil betaald wordt. Handelaars kunnen niet gewond raken, verdwijnen niet, houden hun beroep en worden geen heks of zombie. De prijs staat op de dorpeling zelf (geen bestand). `/lumina trader info` toont de prijs, `/lumina trader remove` maakt hem weer gratis.

## Community (`/gallery`)

Spelers delen hun fan art en builds. `/gallery` of een `[Gallery]`-bord opent het menu:

- **Builds & projects:** goedgekeurde builds met titel, maker, beschrijving en likes. Klik: *wijs me de weg* (kompas). Rechtsklik: liken.
- **Fan art:** map art van spelers. Klik: waar het hangt. Rechtsklik: liken.
- **Post your build** (ga bij je build staan) en **Post your fan art** (houd je map art vast): titel typen, staf keurt het goed.
- Staf (`lumina.admin.gallery`) ziet **To review**: klik = goedkeuren, rechtsklik = afwijzen, shift-klik = erheen. De maker krijgt dan 10 LumiCoins (`gallery.reward`).
- **Galerijlijsten:** hang lege item frames op in de community-ruimte, kijk ernaar en doe `/lumina gallery frame`. Goedgekeurde fan art hangt er vanzelf in, met titel en maker; niemand kan hem pakken of draaien. Maker of staf kan een post weghalen (shift + rechtsklik).

## Lumina Sports (Wii Sports)

Vijf sporten, gespeeld met rechtsklik (krachtmeter) en linksklik (zwaaien). Spelers rechtsklikken een bord met `[Bowling]`, `[Golf]`, `[Baseball]`, `[Tennis]` of `[Boxing]` en de naam van de plek op regel 2, krijgen de bal, club, knuppel, racket of handschoenen zolang ze spelen (geen vrij vak: "maak een vak vrij"), en geven die vanzelf terug als het spel klaar is, ze weglopen, uitloggen of `/sports leave` doen. `/sports` (of een `[Sports]`-bord) toont alle plekken met de weg ernaartoe. Het eerste spel van elke sport per dag levert 10 LumiCoins op (`sports.daily-reward`).

| Sport | Plek maken (staf: ga staan en kijk de goede kant op) | Spelen |
|---|---|---|
| **Bowlen** | `/lumina sports bowling create <naam>` op de foutlijn, kijkend naar de kegels. De kegels staan 18 blokken verder op een baan van 2 breed (`sports.bowling.length/width`): bouw de baan en goten zo. | Ga op de lijn staan waar je wilt loslaten, kijk waarheen, rechtsklik (krachtmeter), rechtsklik nog eens. Draai je hoofd vlak na de worp voor effect (de bal draait af). 10 frames met strikes en spares, scorekaart rechts. |
| **Golf** | `/lumina sports golf create <baan>`, dan op elke tee `/lumina sports golf <baan> tee 1` en in elke hole `/lumina sports golf <baan> cup 1 3` (par 3). | Loop naar je bal, kijk, rechtsklik twee keer. Naar beneden kijken = putten, omhoog = chip of drive. Zand remt, groen (wol/mos) rolt door, water of eraf = 1 strafslag. Na 10 slagen ga je door. |
| **Honkbal** | `/lumina sports baseball create <naam>` op de thuisplaat, kijkend naar de werper (18 blokken). Hek op 60 blokken (`sports.baseball.fence`). | Home-run derby: 10 worpen, linksklik om te slaan. Op tijd = ver; te vroeg naar links, te laat naar rechts; omhoog kijken = hoger. |
| **Tennis** | `/lumina sports tennis create <naam>` midden op het net, kijkend naar één helft. Baan 24 × 9 (`sports.tennis.*`). | Met z'n tweeën, of alleen tegen **Lumi Bot** (na 20 s wachten, of klik het bord nog een keer). Linksklik als de bal dichtbij is; omhoog kijken = lob. Echte telling (15-30-40, deuce), wie 2 games wint. |
| **Boksen** | `/lumina sports boxing create <naam>` midden in de ring (6 × 6, `sports.boxing.size`). | Met z'n tweeën: 3 rondes van 40 s, elke stoot die raakt is een punt, sprinten = harde stoot (2 punten), sneaken = dekking. Niemand raakt gewond. Alleen: 30 s op de bokszak. |

Tennis en boksen wachten 20 seconden op een tweede speler. Er speelt één spel tegelijk per plek; `/lumina sports list` en `/lumina sports remove <naam>` voor staf.

## Parkour

Leg drukplaten neer voor de start, checkpoints (op volgorde) en de finish. Ga op elke plaat staan: `/lumina parkour start <baan>`, `/lumina parkour checkpoint <baan>`, `/lumina parkour finish <baan>`. Spelers starten door op de startplaat te stappen; de tijd staat in de actiebalk. Wie ver onder het laatste checkpoint valt, of twee keer snel sneakt, gaat terug naar dat checkpoint. Vliegen, elytra of teleporteren stopt de run. Bij de finish: persoonlijk record, plek in de top 10, en 10 LumiCoins voor de eerste finish van de dag (`parkour.daily-reward`). Een `[Parkour]`-bord met de baannaam op regel 2 toont het klassement.

## Dierentuin en kinderboerderij

Voor een dierentuin zoals Blijdorp (met een loop-door-oceaan) en een kinderboerderij. Kijk naar een dier (ook vissen, dolfijnen, schildpadden) en doe `/lumina zoo add <naam> | <weetje>`, bijv. `/lumina zoo add Luna | Dolfijnen slapen met één helft van hun hersenen`. Het dier krijgt een naambordje, kan niet gewond raken, niet aan een lijn, niet geschoren, gefokt, bereden of meegenomen worden, en verdwijnt niet. Spelers aaien het met een lege hand (hartjes en geluid) en zien een kaartje met naam, soort en weetje. Babydieren blijven baby (kinderboerderij). `/lumina zoo remove` en `/lumina zoo info`.

## Zitten

In Lumina kan iedereen op een trap of halve plaat (onderste helft) gaan zitten: rechtsklik met een lege hand, sneak om op te staan. Handig voor de hangplek, cafés, het zwembad en de dierentuin. Uit te zetten met `chairs.enabled`, of overal toe te staan met `chairs.only-in-lumina: false`.

## Eigen winkels

Spelers verkopen spullen voor LumiCoins vanuit hun eigen kist of ton. Zet een bord op de kist (of erop):
```
[Sell]
16      ← hoeveel per aankoop
5       ← prijs in LumiCoins
```
De winkel verkoopt het eerste item in de kist. Kopers rechtsklikken het bord; de spullen gaan naar hun inventaris en de LumiCoins direct naar de eigenaar (ook als die offline is). De eigenaar ziet met rechtsklik de voorraad. Alleen de eigenaar en staf kunnen de kist openen of het bord en de kist breken (ook de andere helft van een dubbele kist), en explosies laten ze heel. In een woning of side base kan alleen de eigenaar (en wie hij vertrouwt) er een winkel openen.

## Side bases

Een side base is een plot bij Lumina waar een speler zijn eigen basis bouwt, zodat er een reden is om in de buurt te zijn. Maak hem zoals een woning (`/lumina pos1`, `/lumina pos2`, `/lumina property create <id> <prijs> [wijk]`) en doe daarna `/lumina property kind <id> base`. In het woningenmenu staan side bases in hun eigen tab, met een eigen limiet (`property.max-bases`, standaard 1) naast de appartementen. Bouwbescherming werkt hetzelfde als bij woningen.

## Winkel

Zet in `config.yml` onder `shop:` wat de stad verkoopt (Minecraft-item-id, aantal, prijs in LumiCoins). Staf plaatst een bord met `[Shop]` op regel 1 en het item-id (bijv. `lumina-flag`) op regel 2. Spelers klikken erop om te kopen; de prijs gaat van hun portemonnee af. `/lumina shop` toont alles wat te koop is.

## Automatisch updaten

Elke push naar `main` maakt een genummerde release (`v1.0.0.<build>`) met `Lumina.jar` en `Lumina.jar.sha256`. De plugin kijkt elke 6 uur (en een minuut na het opstarten) of er een nieuwere release is. Zo ja, dan downloadt hij die in de update-map van de server en installeert de server hem bij de volgende herstart. Je hoeft de jar dus niet meer zelf te vervangen. De download wordt alleen bewaard als de SHA-256 klopt en het echt de Lumina-plugin is.

- `/lumina update` kijkt meteen (en downloadt), `/lumina version` laat zien welke versie draait. Staf met `lumina.admin.update` krijgt bij het inloggen te horen dat er een update klaarstaat.
- Instellingen staan in `config.yml` onder `updater:`. De repository moet **openbaar** zijn, anders kan de server de releases niet zien.
- Let op: wie releases in deze repository kan publiceren, kan de plugin op de server updaten.

## LRT: betalen bij het instappen

Zet bij een lijn in `network.yml` `type: lrt` (standaard is `mrt`). Een LRT heeft geen poortjes, maar kost precies hetzelfde als de MRT: het tarief voor de afstand, met dezelfde instellingen (`fares:` in `config.yml`). Wie bij een LRT-station in een trein (minecart) stapt, betaalt meteen het starttarief (LC 1,60) van zijn LumiCoins; bij het uitstappen op een ander LRT-station gaat de rest voor de afstand eraf.

- **Te weinig LumiCoins** voor het starttarief? Dan kun je niet instappen. Kom je bij het uitstappen tekort, dan komen je LumiCoins onder nul en moet je eerst weer verdienen. Zwartrijden kan niet (je betaalt automatisch), dus er is geen boete meer.
- **Monthly Pass:** rijdt gratis mee.
- **Gratis met een baan:** wie een klus heeft aangenomen in een baan met `free-travel`, rijdt gratis mee. Net als bij de poortjes wordt de ritprijs bijgehouden en vervalt die pas als de aanvrager de klus bevestigt. Ook de gratis rit terug na een klus geldt.
- **Al ingecheckt via een MRT-poortje?** Dan hoort de LRT-rit bij die reis en betaal je bij het uitchecken.
- Overstappen, uitstappen en weer instappen of van stoel wisselen binnen 2 minuten telt als dezelfde rit.
- Zet de LRT-stations met `/lumina setstation <code>` op het perron; de trein moet binnen 12 blokken van dat punt staan (`lrt.boarding-radius`).

## Rondleiding voor nieuwe spelers

De eerste keer dat iemand Lumina binnenkomt (of inlogt terwijl hij al in Lumina staat), krijgt hij één keer een korte rondleiding op zijn scherm. Die bestaat uit tien titelschermen van 5 seconden, met dezelfde tekst in de chat om terug te lezen. Ze gaan over de Lumina Card, de MRT-poortjes, de tarieven (altijd de actuele bedragen), betalen in de LRT, `/route`, LumiCoins, banen en `/lulaws`. Aan het eind staat dat je de rondleiding altijd opnieuw kunt zien met `/lumina walkthrough`.

- `/lumina walkthrough skip` stopt de rondleiding; hij komt daarna niet meer vanzelf.
- Logt iemand halverwege uit, dan krijgt hij de rondleiding de volgende keer opnieuw.
- Je hebt een stadsgrens nodig (`/lumina city set`), anders weet de plugin niet wanneer iemand in Lumina is.
- De tekst staat in `messages.yml` onder `walkthrough.steps`, de instellingen in `config.yml` onder `walkthrough:`.
