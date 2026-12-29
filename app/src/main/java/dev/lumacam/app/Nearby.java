package dev.lumacam.app;

import android.content.Context;
import android.net.*;
import android.net.nsd.*;
import android.os.*;
import java.net.*;
import java.util.*;

/** Platform DNS-SD, bounded to the lifetime of a foreground share or a visible device list. */
final class Nearby {
  private static final int DNS = NsdManager.PROTOCOL_DNS_SD;
  private final NsdManager nsd;
  private final ConnectivityManager cm;
  private final Context context;
  private final Network network;
  private final InetAddress address;
  private int prefix;
  private final Handler main = new Handler(Looper.getMainLooper());

  Nearby(Context ctx) {
    context = ctx.getApplicationContext();
    nsd = context.getSystemService(NsdManager.class);
    cm = context.getSystemService(ConnectivityManager.class);
    network = cm.getActiveNetwork();
    address = LocalTls.address(context);
    LinkProperties props = network == null ? null : cm.getLinkProperties(network);
    if (props != null)
      for (LinkAddress link : props.getLinkAddresses())
        if (link.getAddress().equals(address)) prefix = link.getPrefixLength();
  }

  boolean online() {
    return nsd != null
        && address != null
        && prefix > 0
        && network != null
        && network.equals(cm.getActiveNetwork())
        && address.equals(LocalTls.address(context));
  }

  final class Beacon implements AutoCloseable, NsdManager.RegistrationListener {
    private volatile boolean stopped;
    private boolean requested;
    private Runnable callback;
    String name = LanPeer.alias();
    boolean visible;

    void start(StreamServer server, Runnable update) {
      callback = update;
      if (!online() || !address.equals(server.address) || !server.active()) {
        failed();
        return;
      }
      try {
        NsdServiceInfo service = new NsdServiceInfo();
        service.setServiceName(name);
        service.setServiceType(LanPeer.SERVICE);
        service.setPort(LanPeer.PORT);
        service.setAttribute("v", "1");
        service.setAttribute("fp", server.fingerprint);
        if (Build.VERSION.SDK_INT >= 33) service.setNetwork(network);
        nsd.registerService(service, DNS, this);
        requested = true;
      } catch (RuntimeException unsupported) {
        failed();
      }
    }

    boolean onOriginalNetwork() {
      return online();
    }

    boolean active() {
      return !stopped && requested;
    }

    private void failed() {
      if (stopped) return;
      stopped = true;
      visible = false;
      requested = false;
      notifyChange();
    }

    private void notifyChange() {
      if (callback != null) callback.run();
    }

    @Override
    public void onServiceRegistered(NsdServiceInfo s) {
      main.post(
          () -> {
            if (stopped) {
              unregister();
              return;
            }
            name = s.getServiceName();
            visible = true;
            notifyChange();
          });
    }

    @Override
    public void onRegistrationFailed(NsdServiceInfo s, int e) {
      main.post(this::failed);
    }

    @Override
    public void onServiceUnregistered(NsdServiceInfo s) {
      main.post(this::failed);
    }

    @Override
    public void onUnregistrationFailed(NsdServiceInfo s, int e) {
      main.post(this::failed);
    }

    private void unregister() {
      try {
        nsd.unregisterService(this);
      } catch (RuntimeException ignored) {
      }
    }

    @Override
    public void close() {
      if (stopped) return;
      stopped = true;
      visible = false;
      callback = null;
      if (requested) unregister();
    }
  }

  interface Listener {
    void changed(List<LanPeer> found, boolean searching, String message);
  }

  final class Search implements AutoCloseable, NsdManager.DiscoveryListener {
    private final LinkedHashMap<String, NsdServiceInfo> pending = new LinkedHashMap<>();
    private final Map<String, NsdServiceInfo> known = new HashMap<>();
    private final Map<String, LanPeer> resolved = new TreeMap<>();
    private Listener listener;
    private boolean closed, started, resolving;
    private final Runnable timeout = () -> finish("");

    void start(Listener listener) {
      this.listener = listener;
      if (!online()) {
        finish("请连接同一 Wi-Fi 或有线网络");
        return;
      }
      try {
        if (Build.VERSION.SDK_INT >= 33)
          nsd.discoverServices(LanPeer.SERVICE, DNS, network, main::post, this);
        else nsd.discoverServices(LanPeer.SERVICE, DNS, this);
        started = true;
        main.postDelayed(timeout, 12000);
        emit(true, "");
      } catch (RuntimeException unavailable) {
        finish("系统未允许发现，请检查网络或改用扫码");
      }
    }

    void checkNetwork() {
      if (listener != null && !online()) {
        resolved.clear();
        finish("网络已变更，请重新搜索");
        listener = null;
      }
    }

    private void emit(boolean searching, String message) {
      if (listener == null) return;
      Map<String, LanPeer> results = new LinkedHashMap<>();
      for (LanPeer item : resolved.values()) results.putIfAbsent(item.host, item);
      listener.changed(new ArrayList<>(results.values()), searching, message);
    }

    @Override
    public void onServiceFound(NsdServiceInfo s) {
      main.post(
          () -> {
            String name = s.getServiceName();
            if (closed || !LanPeer.supported(name) || known.containsKey(name) || known.size() >= 32)
              return;
            known.put(name, s);
            pending.put(name, s);
            resolveNext();
          });
    }

    @Override
    public void onServiceLost(NsdServiceInfo s) {
      main.post(
          () -> {
            if (closed) return;
            String name = s.getServiceName();
            known.remove(name);
            pending.remove(name);
            if (resolved.remove(name) != null) emit(true, "");
          });
    }

    // Older NSD implementations permit only one outstanding resolution.
    @SuppressWarnings("deprecation")
    private void resolveNext() {
      if (closed || resolving || pending.isEmpty()) return;
      String name = pending.keySet().iterator().next();
      NsdServiceInfo query = pending.remove(name);
      resolving = true;
      try {
        nsd.resolveService(
            query,
            new NsdManager.ResolveListener() {
              public void onResolveFailed(NsdServiceInfo service, int error) {
                main.post(
                    () -> {
                      resolving = false;
                      resolveNext();
                    });
              }

              public void onServiceResolved(NsdServiceInfo service) {
                main.post(
                    () -> {
                      resolving = false;
                      if (closed) return;
                      if (known.get(name) == query
                          && online()
                          && name.equals(service.getServiceName())) {
                        List<InetAddress> hosts =
                            Build.VERSION.SDK_INT >= 34
                                ? service.getHostAddresses()
                                : Collections.singletonList(service.getHost());
                        for (InetAddress host : hosts) {
                          LanPeer peer =
                              LanPeer.parse(
                                  name,
                                  service.getPort(),
                                  service.getAttributes(),
                                  address,
                                  prefix,
                                  host);
                          if (peer != null) {
                            resolved.put(name, peer);
                            emit(true, "");
                            break;
                          }
                        }
                      }
                      resolveNext();
                    });
              }
            });
      } catch (RuntimeException unsupported) {
        resolving = false;
        main.post(this::resolveNext);
      }
    }

    @Override
    public void onDiscoveryStarted(String type) {}

    @Override
    public void onStartDiscoveryFailed(String type, int error) {
      main.post(
          () -> {
            if (!closed) finish("发现服务不可用，可重新搜索或扫码");
          });
    }

    @Override
    public void onStopDiscoveryFailed(String type, int error) {}

    @Override
    public void onDiscoveryStopped(String type) {
      main.post(
          () -> {
            if (!closed) finish("");
          });
    }

    private void finish(String message) {
      stop();
      emit(false, message);
    }

    private void stop() {
      closed = true;
      main.removeCallbacks(timeout);
      pending.clear();
      known.clear();
      if (started)
        try {
          nsd.stopServiceDiscovery(this);
        } catch (RuntimeException ignored) {
        }
      started = false;
    }

    @Override
    public void close() {
      listener = null;
      stop();
      resolved.clear();
    }
  }
}
