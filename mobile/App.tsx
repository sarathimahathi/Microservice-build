import React, { useRef, useState } from "react";
import {
  Alert,
  Button,
  Platform,
  SafeAreaView,
  Text,
  View,
  Linking,
  NativeModules,
} from "react-native";
import { WebView } from "react-native-webview";
import * as Location from "expo-location";
import * as TaskManager from "expo-task-manager";
import * as Notices from "expo-notifications";

const origin = process.env.EXPO_PUBLIC_APP_ORIGIN || "http://localhost:5173";
const task = "circle-location";
// Hold only a short-lived access token in memory. Never save a password to disk.
let share: { group: string; token: string; until: number } | undefined;
async function stop() {
  const previous = share;
  share = undefined;
  if (await Location.hasStartedLocationUpdatesAsync(task))
    await Location.stopLocationUpdatesAsync(task);
  if (previous)
    await fetch(origin + "/api/location/" + previous.group, {
      method: "DELETE",
      headers: { Authorization: "Bearer " + previous.token },
    }).catch(() => {});
}
TaskManager.defineTask<{ locations: Location.LocationObject[] }>(
  task,
  async ({ data, error }) => {
    const active = share;
    if (!active || error || Date.now() >= active.until) {
      await stop();
      return;
    }
    const point = data.locations.at(-1);
    if (!point) return;
    const r = await fetch(
      origin + "/api/location/" + active.group,
      {
        method: "PUT",
        headers: {
          Authorization: "Bearer " + active.token,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          lat: point.coords.latitude,
          lng: point.coords.longitude,
          until: active.until,
        }),
      },
    );
    if (!r.ok) await stop();
  },
);
Notices.setNotificationHandler({
  handleNotification: async () => ({
    shouldShowBanner: true,
    shouldShowList: true,
    shouldPlaySound: true,
    shouldSetBadge: false,
  }),
});
export default function App() {
  const view = useRef<WebView>(null);
  const [active, set] = useState(false);
  const [failed, fail] = useState(false);
  const [dashboardReady, setDashboardReady] = useState(false);
  async function permissions() {
    await Location.requestForegroundPermissionsAsync();
    await Notices.requestPermissionsAsync();
  }
  async function receive(raw: string) {
    const msg = JSON.parse(raw);
    if (msg.type === "chat-dashboard") {
      setDashboardReady(msg.ready === true);
      return;
    }
    if (msg.type === "outbox" && Platform.OS === "android") {
      if (!/^[a-f0-9-]{36}$/.test(msg.uid) || !/^[a-f0-9-]{36}$/.test(msg.id)) return;
      const ok = await NativeModules.CircleOutbox.schedule(msg.uid, msg.cancel === true).catch(()=>false);
      view.current?.injectJavaScript(
        `window.dispatchEvent(new CustomEvent("circle-outbox-result",{detail:${JSON.stringify({id:msg.id,ok})}}));true;`,
      );
      return;
    }
    if (msg.type === "stop") {
      await stop();
      set(false);
      return;
    }
    if (
      msg.type === "start" &&
      /^[a-f0-9-]{36}$/.test(msg.group) &&
      msg.until > Date.now() &&
      msg.until <= Date.now() + 28800000
    ) {
      if (!(await Location.requestForegroundPermissionsAsync()).granted) return;
      if (!(await Location.requestBackgroundPermissionsAsync()).granted) return;
      await stop();
      share = msg;
      await Location.startLocationUpdatesAsync(task, {
        accuracy: Location.Accuracy.Balanced,
        timeInterval: 5000,
        distanceInterval: 10,
        showsBackgroundLocationIndicator: true,
        foregroundService: {
          notificationTitle: "CircleUp",
          notificationBody: "Sharing your live location",
        },
      });
      set(true);
    }
  }
  return (
    <SafeAreaView
      style={{
        flex: 1,
        backgroundColor: "white",
        paddingTop: Platform.OS === "android" ? 32 : 0,
        paddingBottom: Platform.OS === "android" ? 40 : 0,
      }}
    >
      <View style={{ flexDirection: "row", flexWrap: "wrap", justifyContent: "space-between" }}>
        <Button
          title="Enable location"
          onPress={() =>
            permissions().catch(() => Alert.alert("Check device permissions"))
          }
        />
        {dashboardReady && Platform.OS === "android" && (
          <Button
            title="Chat backup"
            color="#087957"
            onPress={() => view.current?.injectJavaScript(
              'window.dispatchEvent(new Event("circle-open-backup"));true;',
            )}
          />
        )}
        {active && (
          <Button
            title="Stop GPS"
            onPress={() => {
              stop();
              set(false);
              view.current?.reload();
            }}
          />
        )}
      </View>
      {failed && (
        <>
          <Text>Check the local server and USB port forwarding.</Text>
          <Button
            title="Retry"
            onPress={() => {
              fail(false);
              view.current?.reload();
            }}
          />
        </>
      )}
      <WebView
        ref={view}
        applicationNameForUserAgent={Platform.OS==="android" ? "CircleOutbox/1" : undefined}
        source={{ uri: origin }}
        geolocationEnabled
        onLoadStart={() => setDashboardReady(false)}
        onError={() => fail(true)}
        onShouldStartLoadWithRequest={(r) => {
          if (
            r.url.startsWith(origin + "/") ||
            (origin === "http://localhost:5173" && r.url.startsWith("http://localhost:8180/")) ||
            r.url === "about:blank" ||
            r.url.startsWith("blob:")
          )
            return true;
          if (r.url.startsWith("https://www.google.com/maps"))
            Linking.openURL(r.url);
          return false;
        }}
        onMessage={(e) => {
          // Android WebMessageListener reports a bare origin. Older WebViews
          // provide a full page URL. Accept only the configured origin.
          if (e.nativeEvent.url === origin || e.nativeEvent.url.startsWith(origin + "/"))
            receive(e.nativeEvent.data).catch(() =>
              Alert.alert("Device feature unavailable"),
            );
        }}
      />
    </SafeAreaView>
  );
}
