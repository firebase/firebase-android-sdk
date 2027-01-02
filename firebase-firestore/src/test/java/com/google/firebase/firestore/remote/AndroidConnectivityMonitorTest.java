// Copyright 2026 Google LLC
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.google.firebase.firestore.remote;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.IpPrefix;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.os.Build;
import androidx.test.core.app.ApplicationProvider;
import com.google.firebase.firestore.remote.ConnectivityMonitor.NetworkStatus;
import java.lang.reflect.Constructor;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowConnectivityManager;
import org.robolectric.shadows.ShadowNetwork;
import org.robolectric.shadows.ShadowNetworkCapabilities;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class AndroidConnectivityMonitorTest {

  private AndroidConnectivityMonitor monitor;
  private ConnectivityManager.NetworkCallback networkCallback;
  private List<NetworkStatus> events;

  @Before
  public void setUp() {
    Context context = ApplicationProvider.getApplicationContext();
    monitor = new AndroidConnectivityMonitor(context);
    events = new ArrayList<>();
    monitor.addCallback(events::add);
    networkCallback = monitor.getDefaultNetworkCallback();
    assertNotNull(networkCallback);
  }

  @After
  public void tearDown() {
    if (monitor != null) {
      monitor.shutdown();
    }
  }

  @Test
  public void onAvailableAndOnLostEmitReachableAndUnreachable() {
    Network network = ShadowNetwork.newInstance(100);

    networkCallback.onAvailable(network);
    networkCallback.onLost(network);

    assertThat(events)
        .containsExactly(NetworkStatus.REACHABLE, NetworkStatus.UNREACHABLE)
        .inOrder();
  }

  @Test
  public void initialPostOnAvailableBurstDoesNotDuplicateReachable() throws Exception {
    Network network = ShadowNetwork.newInstance(101);

    networkCallback.onAvailable(network);
    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_WIFI));
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("wlan0"));
    networkCallback.onBlockedStatusChanged(network, /* blocked= */ false);

    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  public void initialPostOnAvailableBurstForVpnDoesNotDuplicateReachable() throws Exception {
    Network network = ShadowNetwork.newInstance(102);

    networkCallback.onAvailable(network);
    networkCallback.onCapabilitiesChanged(
        network,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_WIFI));
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("tun0"));
    networkCallback.onBlockedStatusChanged(network, /* blocked= */ false);

    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  public void validatedTransitionEmitsReachableOnlyOnRecovery() {
    Network network = ShadowNetwork.newInstance(103);

    networkCallback.onAvailable(network);
    events.clear();

    // Initialize as validated, then lose validation; recovery-only emits nothing on drop.
    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_WIFI));
    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ false, NetworkCapabilities.TRANSPORT_WIFI));
    assertThat(events).isEmpty();

    // Regain validation -> emit REACHABLE.
    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_WIFI));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
    events.clear();

    // Repeated validated updates (e.g. unrelated capability changes) emit nothing.
    NetworkCapabilities meteredUpdate =
        capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_WIFI);
    Shadows.shadowOf(meteredUpdate).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    networkCallback.onCapabilitiesChanged(network, meteredUpdate);
    assertThat(events).isEmpty();
  }

  @Test
  public void vpnTransportDropAndRecoveryEmitsReachableOnlyOnRecovery() {
    Network network = ShadowNetwork.newInstance(104);

    networkCallback.onAvailable(network);
    networkCallback.onCapabilitiesChanged(
        network,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_WIFI));
    events.clear();

    // Underlying Wi-Fi drops so only TRANSPORT_VPN remains -> recovery-only emits nothing.
    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_VPN));
    assertThat(events).isEmpty();

    // Underlying Wi-Fi recovers -> emit REACHABLE.
    networkCallback.onCapabilitiesChanged(
        network,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_WIFI));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
    events.clear();

    // Unchanged [VPN, WIFI] with an unrelated capability update emits nothing.
    NetworkCapabilities unchangedTransports =
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_WIFI);
    Shadows.shadowOf(unchangedTransports)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    networkCallback.onCapabilitiesChanged(network, unchangedTransports);
    assertThat(events).isEmpty();
  }

  @Test
  public void vpnUnderlyingTransportSwitchEmitsReachable() {
    Network network = ShadowNetwork.newInstance(105);

    networkCallback.onAvailable(network);
    networkCallback.onCapabilitiesChanged(
        network,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_WIFI));
    events.clear();

    // Switch underlying transport directly from Wi-Fi to cellular.
    networkCallback.onCapabilitiesChanged(
        network,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_CELLULAR));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
    events.clear();

    // Switch underlying transport to USB (API 31+).
    networkCallback.onCapabilitiesChanged(
        network,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_USB));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  public void vpnStartingWithNoUnderlyingTransportEmitsReachableWhenTransportAppears() {
    Network network = ShadowNetwork.newInstance(106);

    networkCallback.onAvailable(network);
    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_VPN));
    events.clear();

    networkCallback.onCapabilitiesChanged(
        network,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_ETHERNET));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  public void nonVpnTransportChangeDoesNotEmitVpnTransportRecovery() {
    Network network = ShadowNetwork.newInstance(107);

    networkCallback.onAvailable(network);
    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_WIFI));
    events.clear();

    networkCallback.onCapabilitiesChanged(
        network, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_CELLULAR));
    assertThat(events).isEmpty();
  }

  @Test
  public void routeRecoveryFromMissingInterfaceEmitsReachableOnlyOnRecovery() throws Exception {
    Network network = ShadowNetwork.newInstance(108);

    networkCallback.onAvailable(network);
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("wlan0"));
    events.clear();

    // Interface disappears even though a unicast route exists -> recovery-only emits nothing.
    LinkProperties noInterface = new LinkProperties();
    noInterface.addRoute(createUnicastRoute(/* interfaceName= */ null));
    networkCallback.onLinkPropertiesChanged(network, noInterface);
    assertThat(events).isEmpty();

    // Interface and unicast route recover -> emit REACHABLE.
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("wlan0"));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
    events.clear();

    // Unrelated DNS update while routable stays true emits nothing.
    LinkProperties dnsUpdate = routableLinkProperties("wlan0");
    dnsUpdate.setDnsServers(Collections.singletonList(InetAddress.getByName("8.8.8.8")));
    networkCallback.onLinkPropertiesChanged(network, dnsUpdate);
    assertThat(events).isEmpty();
  }

  @Test
  public void routeRecoveryFromUnreachableRoutesOnApi33PlusEmitsReachableOnlyOnRecovery()
      throws Exception {
    Network network = ShadowNetwork.newInstance(109);

    networkCallback.onAvailable(network);
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("wlan0"));
    events.clear();

    // Replace unicast route with unreachable and throw routes -> recovery-only emits nothing.
    LinkProperties nonUnicastRoutes = new LinkProperties();
    nonUnicastRoutes.setInterfaceName("wlan0");
    nonUnicastRoutes.addRoute(createNonUnicastRoute(RouteInfo.RTN_UNREACHABLE));
    nonUnicastRoutes.addRoute(createNonUnicastRoute(RouteInfo.RTN_THROW));
    networkCallback.onLinkPropertiesChanged(network, nonUnicastRoutes);
    assertThat(events).isEmpty();

    // Unicast route returns -> emit REACHABLE.
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("wlan0"));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  @Config(sdk = Build.VERSION_CODES.Q)
  public void routeRecoveryPreApi33UsesNonEmptyRoutes() throws Exception {
    Network network = ShadowNetwork.newInstance(110);

    networkCallback.onAvailable(network);
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("wlan0"));
    events.clear();

    // Routes cleared -> recovery-only emits nothing.
    LinkProperties emptyRoutes = new LinkProperties();
    emptyRoutes.setInterfaceName("wlan0");
    networkCallback.onLinkPropertiesChanged(network, emptyRoutes);
    assertThat(events).isEmpty();

    // Routes restored -> emit REACHABLE.
    networkCallback.onLinkPropertiesChanged(network, routableLinkProperties("wlan0"));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  public void unblockedTransitionEmitsReachableOnlyOnRecovery() {
    Network network = ShadowNetwork.newInstance(111);

    networkCallback.onAvailable(network);
    networkCallback.onBlockedStatusChanged(network, /* blocked= */ false);
    events.clear();

    // Network becomes blocked -> recovery-only emits nothing.
    networkCallback.onBlockedStatusChanged(network, /* blocked= */ true);
    assertThat(events).isEmpty();

    // Network unblocks -> emit REACHABLE.
    networkCallback.onBlockedStatusChanged(network, /* blocked= */ false);
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
    events.clear();

    // Repeated unblocked notifications emit nothing.
    networkCallback.onBlockedStatusChanged(network, /* blocked= */ false);
    assertThat(events).isEmpty();
  }

  @Test
  public void initiallyBlockedNetworkEmitsReachableWhenUnblocked() {
    Network network = ShadowNetwork.newInstance(112);

    networkCallback.onAvailable(network);
    networkCallback.onBlockedStatusChanged(network, /* blocked= */ true);
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
    events.clear();

    networkCallback.onBlockedStatusChanged(network, /* blocked= */ false);
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  public void onLostResetsPerNetworkStateForSubsequentNetwork() throws Exception {
    Network firstNetwork = ShadowNetwork.newInstance(113);
    Network secondNetwork = ShadowNetwork.newInstance(114);

    // Put firstNetwork into dropped/blocked states for every tracked signal.
    networkCallback.onAvailable(firstNetwork);
    networkCallback.onCapabilitiesChanged(
        firstNetwork, capabilities(/* validated= */ false, NetworkCapabilities.TRANSPORT_VPN));
    LinkProperties unroutable = new LinkProperties();
    unroutable.setInterfaceName("tun0");
    networkCallback.onLinkPropertiesChanged(firstNetwork, unroutable);
    networkCallback.onBlockedStatusChanged(firstNetwork, /* blocked= */ true);
    networkCallback.onLost(firstNetwork);

    // Initial burst on secondNetwork must not compare against firstNetwork's cleared state.
    networkCallback.onAvailable(secondNetwork);
    networkCallback.onCapabilitiesChanged(
        secondNetwork,
        capabilities(
            /* validated= */ true,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_WIFI));
    networkCallback.onLinkPropertiesChanged(secondNetwork, routableLinkProperties("tun0"));
    networkCallback.onBlockedStatusChanged(secondNetwork, /* blocked= */ false);

    assertThat(events)
        .containsExactly(
            NetworkStatus.REACHABLE, NetworkStatus.UNREACHABLE, NetworkStatus.REACHABLE)
        .inOrder();
  }

  @Test
  public void staleOnLostForPreviousNetworkDoesNotResetActiveNetworkState() {
    Network firstNetwork = ShadowNetwork.newInstance(115);
    Network secondNetwork = ShadowNetwork.newInstance(116);

    networkCallback.onAvailable(firstNetwork);
    networkCallback.onAvailable(secondNetwork);
    networkCallback.onCapabilitiesChanged(
        secondNetwork, capabilities(/* validated= */ false, NetworkCapabilities.TRANSPORT_WIFI));
    events.clear();

    // A late onLost for firstNetwork emits UNREACHABLE but keeps secondNetwork's unvalidated state.
    networkCallback.onLost(firstNetwork);
    assertThat(events).containsExactly(NetworkStatus.UNREACHABLE);
    events.clear();

    // secondNetwork recovering validation still triggers REACHABLE.
    networkCallback.onCapabilitiesChanged(
        secondNetwork, capabilities(/* validated= */ true, NetworkCapabilities.TRANSPORT_WIFI));
    assertThat(events).containsExactly(NetworkStatus.REACHABLE);
  }

  @Test
  public void shutdownUnregistersDefaultNetworkCallback() {
    Context context = ApplicationProvider.getApplicationContext();
    ConnectivityManager connectivityManager =
        (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    ShadowConnectivityManager shadowConnectivityManager = Shadows.shadowOf(connectivityManager);

    assertThat(shadowConnectivityManager.getNetworkCallbacks()).contains(networkCallback);

    monitor.shutdown();

    assertThat(monitor.getDefaultNetworkCallback()).isNull();
    assertThat(shadowConnectivityManager.getNetworkCallbacks()).doesNotContain(networkCallback);
  }

  private static NetworkCapabilities capabilities(boolean validated, int... transports) {
    NetworkCapabilities caps = ShadowNetworkCapabilities.newInstance();
    ShadowNetworkCapabilities shadowCaps = Shadows.shadowOf(caps);
    for (int transport : transports) {
      shadowCaps.addTransportType(transport);
    }
    if (validated) {
      shadowCaps.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }
    return caps;
  }

  private static LinkProperties routableLinkProperties(String interfaceName) throws Exception {
    LinkProperties linkProperties = new LinkProperties();
    linkProperties.setInterfaceName(interfaceName);
    linkProperties.addRoute(createUnicastRoute(interfaceName));
    return linkProperties;
  }

  private static RouteInfo createUnicastRoute(String interfaceName) throws Exception {
    IpPrefix destination = createIpPrefix("0.0.0.0", 0);
    InetAddress gateway = InetAddress.getByName("192.168.1.1");
    Constructor<RouteInfo> constructor =
        RouteInfo.class.getConstructor(IpPrefix.class, InetAddress.class, String.class, int.class);
    return constructor.newInstance(destination, gateway, interfaceName, RouteInfo.RTN_UNICAST);
  }

  private static RouteInfo createNonUnicastRoute(int routeType) throws Exception {
    IpPrefix destination = createIpPrefix("0.0.0.0", 0);
    Constructor<RouteInfo> constructor = RouteInfo.class.getConstructor(IpPrefix.class, int.class);
    return constructor.newInstance(destination, routeType);
  }

  private static IpPrefix createIpPrefix(String address, int prefixLength) throws Exception {
    Constructor<IpPrefix> constructor = IpPrefix.class.getConstructor(InetAddress.class, int.class);
    return constructor.newInstance(InetAddress.getByName(address), prefixLength);
  }
}
