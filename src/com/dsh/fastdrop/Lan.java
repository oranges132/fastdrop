package com.dsh.fastdrop;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;

/** 取本机局域网 IPv4 地址，优先常见的家用网段。 */
public final class Lan {

    private Lan() {
    }

    public static List<String> ipv4() {
        List<String> list = new ArrayList<String>();
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                try {
                    if (!ni.isUp() || ni.isLoopback()) {
                        continue;
                    }
                } catch (Exception e) {
                    continue;
                }
                List<InterfaceAddress> addrs = ni.getInterfaceAddresses();
                if (addrs == null) {
                    continue;
                }
                for (int i = 0; i < addrs.size(); i++) {
                    InetAddress a = addrs.get(i).getAddress();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        if (ip == null || ip.startsWith("169.254.") || isCgnat(ip) || list.contains(ip)) {
                            continue;
                        }
                        list.add(ip);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        Collections.sort(list, new Comparator<String>() {
            public int compare(String a, String b) {
                return rank(a) - rank(b);
            }
        });
        return list;
    }

    /** 100.64/10 是运营商级 NAT / 部分 VPN 网段，普通局域网里不出现，避免误导。 */
    private static boolean isCgnat(String ip) {
        if (!ip.startsWith("100.")) {
            return false;
        }
        try {
            int second = Integer.parseInt(ip.split("\\.")[1]);
            return second >= 64 && second <= 127;
        } catch (Exception e) {
            return false;
        }
    }

    private static int rank(String ip) {
        if (ip.startsWith("192.168.")) {
            return 0;
        }
        if (ip.startsWith("10.")) {
            return 1;
        }
        if (ip.startsWith("172.")) {
            try {
                int second = Integer.parseInt(ip.split("\\.")[1]);
                if (second >= 16 && second <= 31) {
                    return 2;
                }
            } catch (Exception ignored) {
            }
        }
        return 3;
    }
}
