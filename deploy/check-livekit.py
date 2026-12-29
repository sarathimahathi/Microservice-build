"""Verify the configured Cloud project without joining a call or logging secrets."""
from base64 import urlsafe_b64encode
import hmac
import json
import os
import re
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, Request, build_opener


class NoRedirects(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def encode(data):
    return urlsafe_b64encode(data).rstrip(b"=")


url = os.environ["LIVEKIT_URL"]
if not re.fullmatch(r"wss://[a-z0-9][a-z0-9-]*\.livekit\.cloud", url):
    sys.exit("Expected a LiveKit Cloud project URL.")
now = int(time.time())
claims = {"iss": os.environ["LIVEKIT_API_KEY"], "sub": "circleup-check",
          "nbf": now - 10, "exp": now + 60, "video": {"roomList": True}}
message = encode(b'{"alg":"HS256","typ":"JWT"}') + b"." + encode(json.dumps(claims).encode())
signature = hmac.digest(os.environ["LIVEKIT_API_SECRET"].encode(), message, "sha256")
token = (message + b"." + encode(signature)).decode()
request = Request("https://" + url[6:] + "/twirp/livekit.RoomService/ListRooms",
                  data=b'{"names":["circleup-connection-check"]}',
                  headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
try:
    with build_opener(NoRedirects).open(request, timeout=20) as result:
        if result.status != 200 or not isinstance(json.load(result), dict):
            sys.exit("Unexpected LiveKit response.")
except HTTPError as error:
    sys.exit(f"LiveKit returned HTTP {error.code}. Check the URL and matching API key and secret.")
except (URLError, OSError, ValueError):
    sys.exit("Unable to reach LiveKit Cloud. Check the project URL and network.")
print("LiveKit Cloud accepted the server credentials.")
