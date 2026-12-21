import React, { useRef, useState } from "react";
import {
  Alert,
  Button,
  PermissionsAndroid,
  Platform,
  SafeAreaView,
  Text,
  View,
  Linking,
} from "react-native";
import { WebView } from "react-native-webview";
import * as Location from "expo-location";
import * as TaskManager from "expo-task-manager";
import * as Notices from "expo-notifications";

const origin = "http://localhost:5173";
const task = "circle-location";
// Hold only a short-lived access token in memory. Never save a password to disk.
let share: { group: string; token: string; until: number } | undefined;
async function stop() {
  const previous = share;
  share = undefined;
  if (await Location.hasStartedLocationUpdatesAsync(task))
    await Location.stopLocationUpdatesAsync(task);
  if (previous)
    await fetch(origin + "/api/activity/" + previous.group + "/locations", {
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
      origin + "/api/activity/" + active.group + "/locations",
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
  async function permissions() {
    await Location.requestForegroundPermissionsAsync();
    await Notices.requestPermissionsAsync();
    if (Platform.OS === "android")
      await PermissionsAndroid.requestMultiple([
        PermissionsAndroid.PERMISSIONS.CAMERA,
        PermissionsAndroid.PERMISSIONS.RECORD_AUDIO,
      ]);
  }
  async function receive(raw: string) {
    const msg = JSON.parse(raw);
    if (msg.type === "alert") {
      await Notices.scheduleNotificationAsync({
        content: {
          title: "CircleUp",
          body: msg.call ? "Incoming group call" : "Event reminder",
          sound: "default",
        },
        trigger: null,
      });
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
      }}
    >
      <View style={{ flexDirection: "row", justifyContent: "space-between" }}>
        <Button
          title="Enable device features"
          onPress={() =>
            permissions().catch(() => Alert.alert("Check device permissions"))
          }
        />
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
        source={{ uri: origin }}
        geolocationEnabled
        allowsInlineMediaPlayback
        mediaPlaybackRequiresUserAction={false}
        onError={() => fail(true)}
        onShouldStartLoadWithRequest={(r) => {
          if (
            r.url.startsWith(origin + "/") ||
            r.url.startsWith("http://localhost:8180/") ||
            r.url === "about:blank" ||
            r.url.startsWith("blob:")
          )
            return true;
          if (r.url.startsWith("https://www.google.com/maps"))
            Linking.openURL(r.url);
          return false;
        }}
        onMessage={(e) => {
          if (e.nativeEvent.url.startsWith(origin + "/"))
            receive(e.nativeEvent.data).catch(() =>
              Alert.alert("Device feature unavailable"),
            );
        }}
      />
    </SafeAreaView>
  );
}
