package com.rdx.lite;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Auto-select rules, plain Java (no Android APIs) so CI can unit-test them. */
final class Pick {
    /** Most servers tried per auto connect after the delay test. */
    static final int MAX_TRIES = 3;
    /** Per-server delay-test timeout (ms) in auto mode. */
    static final int TEST_TIMEOUT = 4000;
    /** Hard cap for the whole search (ms). */
    static final int SEARCH_DEADLINE = 9000;

    private Pick() { }

    /**
     * Order in which servers are delay-tested: the last working one first,
     * then servers that answered fastest last time, then untested ones in
     * list order, then those that failed last time.
     */
    static List<String> testOrder(List<String> links, String last, final Map<String, Integer> prev) {
        List<String> ok = new ArrayList<String>(), unknown = new ArrayList<String>(), bad = new ArrayList<String>();
        for (String l : links) {
            if (l.equals(last)) continue;
            Integer d = prev == null ? null : prev.get(l);
            if (d == null || d == 0 || d == -2) unknown.add(l);
            else if (d > 0) ok.add(l);
            else bad.add(l);
        }
        Collections.sort(ok, new Comparator<String>() {
            public int compare(String a, String b) { return prev.get(a) - prev.get(b); }
        });
        List<String> out = new ArrayList<String>();
        if (last != null && links.contains(last)) out.add(last);
        out.addAll(ok);
        out.addAll(unknown);
        out.addAll(bad);
        return out;
    }

    /**
     * When to stop waiting for more results, given when (ms since the search
     * started) the first server answered: half that time again, at least
     * 700 ms, never past the deadline. Fast first answers end the search fast.
     */
    static long stopAt(long firstOkAt) {
        long extra = Math.max(700, firstOkAt / 2);
        return Math.min(SEARCH_DEADLINE, firstOkAt + extra);
    }

    /** Servers to try, best first: only ones that answered, fastest first, at most MAX_TRIES. */
    static List<String> ranking(Map<String, Integer> results) {
        List<Map.Entry<String, Integer>> good = new ArrayList<Map.Entry<String, Integer>>();
        for (Map.Entry<String, Integer> e : results.entrySet()) if (e.getValue() != null && e.getValue() > 0) good.add(e);
        Collections.sort(good, new Comparator<Map.Entry<String, Integer>>() {
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) { return a.getValue() - b.getValue(); }
        });
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < good.size() && i < MAX_TRIES; i++) out.add(good.get(i).getKey());
        return out;
    }
}
