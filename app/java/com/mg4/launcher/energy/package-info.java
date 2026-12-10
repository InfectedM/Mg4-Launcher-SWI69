/**
 * Built-in energy screen of the launcher (SWI69 only).
 * <p>
 * Based on MG4 Energia by Ernesto Micco (com.mg4.energia): charging, scheduled charging, smart battery heating,
 * consumption, V2L, charging statistics with the DC curve, replacement of the original SAIC Energy app, return to the
 * previous app and self-check with command test. Ported into the launcher: it uses the launcher's car connection
 * (VehicleClient / CarBms), charging animation, theme, language and accessibility service, and it never uploads
 * anything (no log sending, no own updater, no network access).
 */
package com.mg4.launcher.energy;
