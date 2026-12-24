# La Ruota della Fortuna

Gioco per Android TV: la TV mostra tabellone e ruota e fa da server, i telefoni si collegano dal browser (niente da installare).

## Installare sulla TV

    ./gradlew :app:assembleRelease
    adb connect IP_DELLA_TV
    adb install -r app/build/outputs/apk/release/app-release.apk

In alternativa copia l'APK su una chiavetta USB e aprilo con un gestore di file della TV.
L'APK è firmato con la chiave di debug del PC: va bene per uso privato, non per il Play Store.

## Giocare

1. Apri l'app sulla TV e inquadra il QR con i telefoni (stessa rete Wi-Fi, massimo 12 giocatori).
2. Inizia la partita dal telecomando oppure dal telefono di chi è entrato per primo.
3. Telecomando: OK continua, Indietro apre il menu (pausa, salta, termina, esci).

La voce di Gerry Scotti si accende o spegne prima di iniziare e dal menu di pausa, su TV e sul telefono di chi gestisce.

## Regole

- 5 manche con la ruota e 5 round veloci alternati (numeri modificabili prima di iniziare).
- Ruota: 25 spicchi uguali, un solo 2000 oro, un mistero, 3 Passa, 2 Bancarotta. "Mischia la partenza" cambia solo il punto da cui parte.
- Una consonante vale il valore dello spicchio per quante volte compare. Una vocale costa 500 €.
- Spicchio mistero ("500 ?"): se la consonante c'è, si prendono 500 € per ogni lettera oppure si sceglie una di due carte
  coperte, 3.000 € o bancarotta. Se non c'è, il turno passa.
- Le lettere già chiamate non vengono mostrate: chi ne ripete una perde il turno.
- Se chi deve giocare è scollegato ha 15 secondi per rientrare, poi il turno passa.
- Chi risolve incassa i soldi della manche (almeno 500 €), gli altri perdono i loro.
- Round veloce: le lettere compaiono da sole, chi si prenota risponde; chi sbaglia è fuori da quel round.
  In palio sempre 700 €. Chi vince inizia la manche successiva.

## Modificare

- Frasi e definizioni: `core/src/main/resources/frasi.txt`
- Spicchi: `core/src/main/kotlin/it/ruota/core/Wheel.kt`
- Suoni: aggiungi in `assets/audio` file chiamati `bancarotta_N`, `nolettera_N`, `passa_N`, `timeout_N`, `vittoria_N` (.mp3), poi ricrea l'APK
- Tempi e costi: in fondo a `core/src/main/kotlin/it/ruota/core/Engine.kt`
- Prova su PC: `./gradlew :core:run`, poi `http://localhost:8080/tv`
- Test: `./gradlew :core:test`

I font Shrikhand e Sofia Sans sono distribuiti con licenza SIL OFL (testi in `core/src/main/resources/web/fonts`).
