package com.rdx.lite;

import android.util.Base64;

import org.json.JSONObject;

/** Parses RdxVpn's zedsecure:// IKEv2 lines. No platform VPN classes here, so it loads on any Android version. */
final class IkeLink {
    static final class Profile {
        String name = "", server = "", remoteId = "", localId = "", auth = "eap_mschapv2", user = "", pass = "", psk = "";
        int mtu = 1280;
    }

    private IkeLink() { }

    /** Android 11+ with the IPsec tunnel feature. */
    static boolean supported(android.content.Context c) {
        return android.os.Build.VERSION.SDK_INT >= 30 && c.getPackageManager().hasSystemFeature("android.software.ipsec_tunnels");
    }


    static boolean isIke(String l) {
        return l.regionMatches(true, 0, "zedsecure://", 0, 12);
    }

    /** The IKEv2 profile in a zedsecure:// line, or null (other kinds, sealed secrets, bad data). */
    static Profile parse(String l) {
        if (!isIke(l)) return null;
        try {
            String b = l.substring(12);
            int h = b.indexOf('#');
            if (h >= 0) b = b.substring(0, h);
            while (b.endsWith("=")) b = b.substring(0, b.length() - 1);
            JSONObject j = new JSONObject(new String(Base64.decode(b, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), "UTF-8"));
            JSONObject s = j.getJSONObject("s");
            if (!"ikev2".equals(s.optString("kind"))) return null;
            JSONObject st = s.getJSONObject("settings");
            Profile p = new Profile();
            p.name = j.optString("n", "");
            p.server = st.optString("server", "").trim();
            p.remoteId = st.optString("remoteId", "").trim();
            p.localId = st.optString("localId", "").trim();
            p.auth = st.optString("authType", "eap_mschapv2");
            p.user = st.optString("username", "").trim();
            p.pass = st.optString("password", "");
            p.psk = st.optString("psk", "");
            p.mtu = Math.max(1280, Math.min(1500, st.optInt("mtu", 1280)));
            if (p.server.isEmpty()) return null;
            if ("eap_mschapv2".equals(p.auth)) {
                if (p.user.isEmpty() || p.pass.isEmpty() || p.pass.startsWith("zsx:")) return null;
            } else if ("psk".equals(p.auth)) {
                if (p.psk.isEmpty() || p.psk.startsWith("zsx:")) return null;
            } else return null; // certificate auth needs a key from the phone's key store
            if (p.name.isEmpty()) p.name = "IKEv2 " + p.server;
            return p;
        } catch (Exception e) {
            return null;
        }
    }

}
