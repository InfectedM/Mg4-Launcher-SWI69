package com.mg4.launcher.ui;

import com.mg4.launcher.energy.EnergyCar.Cmd;
import com.mg4.launcher.energy.Transfer;
import com.mg4.launcher.svc.VehicleClient.State;

/** Only keep a cockpit confirmation open while the choice still refers to the same action. */
final class CockpitState {
    private CockpitState() {}

    static Transfer transfer(State s) {
        return s.connected && s.bmsAvailable
                ? Transfer.action(s.bmsStatus, s.chargeControl, s.dischargeControl, s.plugProp, s.bmsSoc, s.dischargeLimit)
                : Transfer.UNKNOWN;
    }

    static boolean sameChoice(Cmd cmd, State from, State now) {
        if (!from.connected || !now.connected) return false;
        if (cmd == null) return true; // manual driving profile, independent of the BMS
        if (!from.bmsAvailable || !now.bmsAvailable) return false;
        switch (cmd) {
            case LIMIT:
                return now.chargeLimitCode >= 1 && now.chargeLimitCode <= 7 && now.chargeLimitCode == from.chargeLimitCode;
            case CURRENT:
                return now.currentLimit >= 1 && now.currentLimit <= 4 && now.currentLimit == from.currentLimit;
            case UNLOCK:
                return from.chargeLock == 1 && now.chargeLock == 1;
            case HEAT:
                return (now.bmsHeat == 0 || now.bmsHeat == 1) && now.bmsHeat == from.bmsHeat;
            case SCHEDULE:
            case SCHEDULE_WINDOW:
                return now.schedMode >= 1 && now.schedMode == from.schedMode
                        && now.schedStartH == from.schedStartH && now.schedStartM == from.schedStartM
                        && now.schedEndH == from.schedEndH && now.schedEndM == from.schedEndM;
            case CHARGE:
            case V2L:
                return Transfer.v2l(now.bmsStatus) == (cmd == Cmd.V2L)
                        && Transfer.v2l(from.bmsStatus) == (cmd == Cmd.V2L)
                        && transfer(now).available() && transfer(from) == transfer(now);
            default:
                return false;
        }
    }

    static boolean climateKnown(State s) {
        return s.connected && (s.hvacPower == 0 || s.hvacPower == 1);
    }
}
