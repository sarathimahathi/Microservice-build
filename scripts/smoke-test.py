#!/usr/bin/env python3
"""Run the CircleUp demo through the local gateway with synthetic accounts only."""
import json
import os
import uuid
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

BASE = os.getenv("CIRCLEUP_URL", "http://127.0.0.1:8080").rstrip("/")
if urlsplit(BASE).hostname not in {"localhost", "127.0.0.1", "::1"}:
    raise SystemExit("This smoke test is only for a disposable local stack.")
TAG = uuid.uuid4().hex[:10]
PASSWORD = uuid.uuid4().hex + "aA1!"

def call(method, path, statuses, value=None, token=None):
    headers = {"Accept": "application/json"}
    payload = None
    if value is not None:
        headers["Content-Type"] = "application/json"
        payload = json.dumps(value).encode()
    if token:
        headers["Authorization"] = "Bearer " + token
    request = Request(BASE + path, data=payload, method=method, headers=headers)
    try:
        with urlopen(request, timeout=15) as response:
            status, data = response.status, response.read()
    except HTTPError as response:
        status, data = response.code, response.read()
    statuses = (statuses,) if isinstance(statuses, int) else statuses
    if status not in statuses:
        raise RuntimeError(f"{method} {path.rsplit('/', 1)[-1] if '/invitations/' not in path else '(invitation)'}: expected {statuses}, got {status}.")
    if status < 400 and data:
        return json.loads(data)
    return None

def login_as(label):
    email = f"smoke-{label}-{TAG}@example.test"
    registered = call("POST","/api/v1/auth/register",201,
        {"email":email,"password":PASSWORD,"dateOfBirth":"2000-01-15","displayName":f"Smoke {label}"})
    tokens = call("POST","/api/v1/auth/login",200,{"email":email,"password":PASSWORD})
    assert registered["id"]
    return registered["id"], tokens["accessToken"], tokens["refreshToken"]

call("GET","/actuator/health",200)
call("GET","/api/v1/groups",401)
call("GET","/api/v1/groups",401,token="invalid.token.value")
owner_id, owner, refresh = login_as("Owner")
member_id, member, _ = login_as("Member")
_, outsider, _ = login_as("Outsider")
assert call("GET","/api/v1/users/me",200,token=owner)["id"] == owner_id
call("GET","/api/v1/admin/policies",403,token=owner)
call("GET",f"/internal/users/{owner_id}",(401,403,404),token=owner)
print("PASS: registration, login, signed JWT, role gates and private gateway routes")

group = call("POST","/api/v1/groups",(200,201),{"name":f"Smoke Group {TAG}"},owner)["groupId"]
group_url = f"/api/v1/groups/{group}"
call("GET",group_url,(403,404),token=outsider)
invite = call("POST",group_url+"/invitations",(200,201),{"channel":"LINK"},owner)["token"]
accept = f"/api/v1/invitations/{invite}/accept"
replay_1 = call("POST",accept,(200,201),token=member)
replay_2 = call("POST",accept,(200,201),token=member)
assert replay_1["membershipId"] == replay_2["membershipId"]
call("GET",group_url,200,token=member)
print("PASS: group creation, membership and idempotent invitation acceptance")

locations = group_url+"/locations"
created = call("POST",group_url+"/location-sessions",201,{"durationMinutes":3},owner)
share = "/api/v1/location-sessions/"+created["id"]
call("PUT",share,204,{"latitude":12.3456,"longitude":76.5432},owner)
points = call("GET",locations,200,token=member)
assert any(p.get("latitude")==12.3456 and p.get("longitude")==76.5432 for p in points)
call("GET",locations,(403,404),token=outsider)
call("DELETE",share,204,token=owner)
assert call("GET",locations,200,token=member) == []
pin = call("POST",group_url+"/location-pins",201,{"latitude":12.34,"longitude":76.54},owner)
assert any(p.get("id")==pin["id"] for p in call("GET",locations,200,token=member))
call("DELETE",f"{group_url}/members/{member_id}",(200,204),token=owner)
call("GET",locations,(403,404),token=member)
call("DELETE","/api/v1/location-pins/"+pin["id"],204,token=owner)
print("PASS: live point, pin, stop-sharing and removed-member access denial")

new = call("POST","/api/v1/auth/refresh",200,{"refreshToken":refresh})
assert new["refreshToken"] != refresh
call("POST","/api/v1/auth/refresh",(400,401,403),{"refreshToken":refresh})
# Use a fresh session for logout because replay may intentionally revoke the entire refresh family.
owner_tokens = call("POST","/api/v1/auth/login",200,
    {"email":f"smoke-Owner-{TAG}@example.test","password":PASSWORD})
logout_token = owner_tokens["refreshToken"]
call("POST","/api/v1/auth/logout",(200,204),{"refreshToken":logout_token})
call("POST","/api/v1/auth/refresh",(400,401,403),{"refreshToken":logout_token})
print("PASS: refresh rotation, replay rejection and logout")

if os.getenv("CIRCLEUP_SMOKE_ADMIN_EMAIL") and os.getenv("CIRCLEUP_SMOKE_ADMIN_PASSWORD"):
    admin = call("POST","/api/v1/auth/login",200,{"email":os.environ["CIRCLEUP_SMOKE_ADMIN_EMAIL"],
        "password":os.environ["CIRCLEUP_SMOKE_ADMIN_PASSWORD"]})["accessToken"]
    policies = "/api/v1/admin/policies"
    published = call("GET",policies,200,token=admin)
    baseline = next(p for p in published if p["scopeType"] == "GLOBAL")
    # Publish an isolated fictional scope; leave GLOBAL and existing scopes unchanged.
    draft = call("POST",policies,201,{"scopeType":"ORGANIZATION","scopeKey":"smoke-"+TAG,
        "expectedVersion":0,"rules":dict(baseline["rules"],locationEnabled=False)},admin)
    released = call("POST",f"{policies}/{draft['version']}/publish",200,token=admin)
    assert released["version"] == draft["version"]
    assert any(p["version"] == draft["version"] for p in call("GET",policies+"/history",200,token=admin))
    call("PATCH",f"/api/v1/admin/users/{owner_id}/status",(200,204),{"status":"SUSPENDED"},admin)
    call("GET",group_url,(401,403,404),token=owner)
    print("PASS: policy draft/publish/history and suspended-account denial")
