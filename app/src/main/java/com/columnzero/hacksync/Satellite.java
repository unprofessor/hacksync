package com.columnzero.hacksync;

import java.util.ArrayList;
import java.util.List;

/** One tracked satellite, however many of its frequencies the receiver reports. */
final class Satellite {
    final int constellation; // GnssStatus.CONSTELLATION_*
    final int id;
    final float dbHz;        // C/N0 of the strongest signal
    final boolean used;      // in the position and time fix, on any frequency

    Satellite(int constellation, int id, float dbHz, boolean used) {
        this.constellation = constellation;
        this.id = id;
        this.dbHz = dbHz;
        this.used = used;
    }

    /** Adds a signal to the list, merging it with the same satellite's other signals. */
    static void add(List<Satellite> list, Satellite s) {
        if (s.dbHz <= 0) return; // known to be overhead, but not received
        for (int i = 0; i < list.size(); i++) {
            Satellite o = list.get(i);
            if (o.constellation == s.constellation && o.id == s.id) {
                list.set(i, new Satellite(s.constellation, s.id, Math.max(o.dbHz, s.dbHz),
                        o.used || s.used));
                return;
            }
        }
        list.add(s);
    }

    static List<Satellite> in(List<Satellite> list, int constellation) {
        List<Satellite> found = new ArrayList<>();
        for (Satellite s : list) if (s.constellation == constellation) found.add(s);
        return found;
    }
}
