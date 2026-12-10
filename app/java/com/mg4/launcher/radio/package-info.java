/**
 * Built-in radio screen of the launcher (SWI69 Color Radio).
 * <p>
 * Credit: based on MG4 Radio (com.mg4.radio) by Ernesto Micco (ernestomicco2026-cell), rewritten in English for this
 * fork: its screen layout, the replacement of the original radio app (Guardiano → {@link com.mg4.launcher.radio.RadioGuard}),
 * the return on closing (Ritorno → {@link com.mg4.launcher.radio.RadioReturn}), the check before replacing
 * (Verifica → {@link com.mg4.launcher.radio.RadioCheck}), the most played stations (Ascolti) and its translations.
 * The radio itself goes through the launcher's own MediaClient (radio service, station lists, favourites, logos);
 * MG4 Radio's log upload, bridge and updater are not part of the launcher.
 */
package com.mg4.launcher.radio;
