import React from "react";
import { SafeAreaView, StatusBar } from "react-native";
import { WebView } from "react-native-webview";

const home = "http://localhost:5173/";
const identity = "http://localhost:8180/";

export default function App() {
  return (
    <SafeAreaView style={{ flex: 1, paddingTop: StatusBar.currentHeight }}>
      <WebView
        source={{ uri: home }}
        onShouldStartLoadWithRequest={({ url }) =>
          url.startsWith(home) || url.startsWith(identity) || url === "about:blank"
        }
      />
    </SafeAreaView>
  );
}
