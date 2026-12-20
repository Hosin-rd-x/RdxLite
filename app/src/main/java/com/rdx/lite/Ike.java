package com.rdx.lite;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Ikev2VpnProfile;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnManager;
import android.net.VpnProfileState;
import android.net.eap.EapSessionConfig;
import android.net.ipsec.ike.ChildSaProposal;
import android.net.ipsec.ike.IkeFqdnIdentification;
import android.net.ipsec.ike.IkeIdentification;
import android.net.ipsec.ike.IkeIpv4AddrIdentification;
import android.net.ipsec.ike.IkeRfc822AddrIdentification;
import android.net.ipsec.ike.IkeSaProposal;
import android.net.ipsec.ike.IkeSessionParams;
import android.net.ipsec.ike.IkeTunnelConnectionParams;
import android.net.ipsec.ike.SaProposal;
import android.net.ipsec.ike.TunnelModeChildSessionParams;
import android.os.Build;
import android.system.OsConstants;

import java.net.InetAddress;

/**
 * IKEv2 lines (RdxVpn's zedsecure:// payload with kind "ikev2") run on
 * Android's own IKEv2 client (VpnManager, Android 11+), so no native code is
 * added. Servers use RSA certificates from a public CA (Android rejects the
 * ECDSA chain), checked against the system trust store.
 * On Android 13+ the profile is built like RdxVpn's (MOBIKE, any remote ID,
 * explicit proposals) with Android's simple builder as fallback.
 */
final class Ike {
    private Ike() { }

    // ---------- platform calls (Android 11+) ----------

    /** Hands the profile to Android. Returns the consent screen intent, or null when consent is already given. */
    @TargetApi(30)
    static Intent provision(Context c, IkeLink.Profile p) throws Exception {
        VpnManager vm = (VpnManager) c.getSystemService(Context.VPN_MANAGEMENT_SERVICE);
        if (vm == null) throw new Exception("VPN manager");
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Ikev2VpnProfile adv = advanced(p);
                if (adv != null) return vm.provisionVpnProfile(adv);
            } catch (SecurityException e) {
                throw e;
            } catch (Exception ignored) {
                // fall back to the simple builder
            }
        }
        return vm.provisionVpnProfile(simple(p));
    }

    @TargetApi(30)
    private static Ikev2VpnProfile simple(IkeLink.Profile p) {
        Ikev2VpnProfile.Builder b = new Ikev2VpnProfile.Builder(p.server, p.localId.isEmpty() ? (p.user.isEmpty() ? p.server : p.user) : p.localId);
        b.setMaxMtu(p.mtu);
        b.setMetered(false);
        if ("psk".equals(p.auth)) b.setAuthPsk(p.psk.getBytes());
        else b.setAuthUsernamePassword(p.user, p.pass, null); // null: system CAs
        return b.build();
    }

    @TargetApi(33)
    private static Ikev2VpnProfile advanced(IkeLink.Profile p) throws Exception {
        IkeSessionParams.Builder ike = new IkeSessionParams.Builder();
        ike.setServerHostname(p.server);
        ike.setLocalIdentification(ident(p.localId.isEmpty() ? (p.user.isEmpty() ? p.server : p.user) : p.localId));
        ike.setRemoteIdentification(ident(p.remoteId.isEmpty() ? p.server : p.remoteId));
        ike.addIkeOption(IkeSessionParams.IKE_OPTION_MOBIKE);
        ike.addIkeOption(IkeSessionParams.IKE_OPTION_ACCEPT_ANY_REMOTE_ID);
        if ("psk".equals(p.auth)) ike.setAuthPsk(p.psk.getBytes());
        else ike.setAuthEap(null, new EapSessionConfig.Builder().setEapMsChapV2Config(p.user, p.pass).build());
        ike.addIkeSaProposal(ikeProp(SaProposal.ENCRYPTION_ALGORITHM_AES_CBC, 256, SaProposal.INTEGRITY_ALGORITHM_HMAC_SHA2_512_256, SaProposal.PSEUDORANDOM_FUNCTION_SHA2_512, SaProposal.DH_GROUP_2048_BIT_MODP));
        ike.addIkeSaProposal(ikeProp(SaProposal.ENCRYPTION_ALGORITHM_AES_CBC, 256, SaProposal.INTEGRITY_ALGORITHM_HMAC_SHA2_512_256, SaProposal.PSEUDORANDOM_FUNCTION_SHA2_512, SaProposal.DH_GROUP_CURVE_25519));
        ike.addIkeSaProposal(ikeProp(SaProposal.ENCRYPTION_ALGORITHM_AES_CBC, 128, SaProposal.INTEGRITY_ALGORITHM_HMAC_SHA2_256_128, SaProposal.PSEUDORANDOM_FUNCTION_SHA2_256, SaProposal.DH_GROUP_2048_BIT_MODP));
        ike.addIkeSaProposal(ikeProp(SaProposal.ENCRYPTION_ALGORITHM_AES_GCM_16, 256, -1, SaProposal.PSEUDORANDOM_FUNCTION_SHA2_256, SaProposal.DH_GROUP_2048_BIT_MODP));
        ike.addIkeSaProposal(ikeProp(SaProposal.ENCRYPTION_ALGORITHM_AES_GCM_16, 256, -1, SaProposal.PSEUDORANDOM_FUNCTION_SHA2_256, SaProposal.DH_GROUP_CURVE_25519));
        TunnelModeChildSessionParams.Builder child = new TunnelModeChildSessionParams.Builder();
        child.addChildSaProposal(childProp(SaProposal.ENCRYPTION_ALGORITHM_AES_CBC, 256, SaProposal.INTEGRITY_ALGORITHM_HMAC_SHA2_512_256));
        child.addChildSaProposal(childProp(SaProposal.ENCRYPTION_ALGORITHM_AES_CBC, 128, SaProposal.INTEGRITY_ALGORITHM_HMAC_SHA2_256_128));
        child.addChildSaProposal(childProp(SaProposal.ENCRYPTION_ALGORITHM_AES_GCM_16, 256, -1));
        child.addChildSaProposal(childProp(SaProposal.ENCRYPTION_ALGORITHM_AES_GCM_16, 128, -1));
        child.addInternalAddressRequest(OsConstants.AF_INET);
        child.addInternalAddressRequest(OsConstants.AF_INET6);
        child.addInternalDnsServerRequest(OsConstants.AF_INET);
        child.addInternalDnsServerRequest(OsConstants.AF_INET6);
        Ikev2VpnProfile.Builder b = new Ikev2VpnProfile.Builder(new IkeTunnelConnectionParams(ike.build(), child.build()));
        b.setMaxMtu(p.mtu);
        b.setMetered(false);
        b.setRequiresInternetValidation(true);
        if (Build.VERSION.SDK_INT >= 34) b.setAutomaticNattKeepaliveTimerEnabled(true);
        return b.build();
    }

    @TargetApi(31)
    private static IkeSaProposal ikeProp(int enc, int len, int integ, int prf, int dh) {
        IkeSaProposal.Builder b = new IkeSaProposal.Builder().addEncryptionAlgorithm(enc, len);
        if (integ >= 0) b.addIntegrityAlgorithm(integ);
        return b.addPseudorandomFunction(prf).addDhGroup(dh).build();
    }

    @TargetApi(31)
    private static ChildSaProposal childProp(int enc, int len, int integ) {
        ChildSaProposal.Builder b = new ChildSaProposal.Builder().addEncryptionAlgorithm(enc, len);
        if (integ >= 0) b.addIntegrityAlgorithm(integ);
        return b.build();
    }

    @TargetApi(31)
    private static IkeIdentification ident(String v) throws Exception {
        if (v.startsWith("@@")) return new IkeRfc822AddrIdentification(v.substring(2));
        if (v.startsWith("@")) return new IkeFqdnIdentification(v.substring(1));
        if (v.contains("@")) return new IkeRfc822AddrIdentification(v);
        if (v.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) return new IkeIpv4AddrIdentification((java.net.Inet4Address) InetAddress.getByName(v));
        return new IkeFqdnIdentification(v);
    }

    @TargetApi(30)
    @SuppressWarnings("deprecation")
    static void start(Context c) throws Exception {
        VpnManager vm = (VpnManager) c.getSystemService(Context.VPN_MANAGEMENT_SERVICE);
        if (Build.VERSION.SDK_INT >= 33) vm.startProvisionedVpnProfileSession();
        else vm.startProvisionedVpnProfile();
    }

    static void stop(Context c) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            VpnManager vm = (VpnManager) c.getSystemService(Context.VPN_MANAGEMENT_SERVICE);
            vm.stopProvisionedVpnProfile();
        } catch (Throwable ignored) { }
    }

    static final int UNKNOWN = -1, DOWN = 0, CONNECTING = 1, UP = 2, FAILED = 3;

    /** The platform session's state on Android 13+; on 11–12 only whether a VPN network exists. */
    static int state(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                VpnManager vm = (VpnManager) c.getSystemService(Context.VPN_MANAGEMENT_SERVICE);
                VpnProfileState s = vm.getProvisionedVpnProfileState();
                if (s == null) return DOWN;
                switch (s.getState()) {
                    case VpnProfileState.STATE_CONNECTED: return UP;
                    case VpnProfileState.STATE_CONNECTING: return CONNECTING;
                    case VpnProfileState.STATE_FAILED: return FAILED;
                    default: return DOWN;
                }
            } catch (Throwable t) {
                return UNKNOWN;
            }
        }
        return vpnNetwork(c) ? UP : CONNECTING;
    }

    @TargetApi(23)
    static boolean vpnNetwork(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }
}
