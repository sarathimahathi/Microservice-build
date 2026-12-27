# CircleUp on Vercel and a free Ubuntu server

This is a small test deployment. The VM runs the existing production Compose stack. Vercel serves the browser app. Your laptop can be switched off after deployment. The server starts with empty databases. It does not copy local accounts, chats or attachments.

## 1. Create the server

1. Sign up at [Oracle Cloud Free Tier](https://www.oracle.com/cloud/free/). Most accounts require phone and card verification. Stay on the free account. Choose your home region carefully.
2. Under Compute → Instances → Create instance, choose Ubuntu 24.04 LTS for ARM and the **Always Free eligible** VM.Standard.A1.Flex shape. Use at most 2 OCPUs, 12 GB RAM and one 80 GB boot volume, assuming no other resources consume this allowance. Check the [current free limits](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm) in your account. Stop if there is an ongoing charge. If capacity runs out, try another availability domain in the same region or wait.
3. Choose a public subnet with an internet gateway and public IPv4. Save the SSH private key securely on your laptop. Copy the VM's public IP.
4. In the subnet security list or network security group, allow inbound TCP 80 and 443 from 0.0.0.0/0. Restrict TCP 22 to your own public IP with /32. Check for an existing broad SSH rule before you finish. Leave database, gateway and application ports private. Check the Ubuntu firewall if HTTP and HTTPS are blocked. Avoid flushing firewall rules.

## 2. Reserve a hostname and call service

1. Sign in to [Duck DNS](https://www.duckdns.org/), pick an available subdomain and point it to the VM's public IP. Replace circleup-example.duckdns.org below with your own hostname. Confirm the address with `nslookup circleup-example.duckdns.org`. Update DNS if the public IP changes.
2. In [LiveKit Cloud](https://cloud.livekit.io/), create a free Build project. In the project settings copy the WebSocket URL and generate an API key and secret. The call container requires these even if you only want chat initially. Check the [free plan limits](https://docs.livekit.io/deploy/admin/quotas-and-limits/) before inviting others.
3. In Vercel → microservice-build → Settings → Domains, copy your stable frontend hostname. Use the exact origin with https:// and no trailing slash. Avoid a temporary deployment URL.

## 3. Upload from Windows PowerShell

Run these commands in the repository root. Change the key filename and example IP first. Verify the server fingerprint when connecting.

```powershell
$key = "$HOME\Downloads\circleup.key"
$ip = "203.0.113.10"
python deploy/package.py
scp -i $key .\dist\CircleUp-server.tar.gz "ubuntu@${ip}:~/"
ssh -i $key "ubuntu@$ip"
```

## 4. Prepare Ubuntu

For a fresh Ubuntu VM, follow [Docker's Ubuntu installation guide](https://docs.docker.com/engine/install/ubuntu/) under Install using the apt repository. Install Engine, Buildx and the Compose plugin. Then run the following in the SSH terminal.

```sh
sudo docker version
sudo docker compose version
cd ~
tar -xzf CircleUp-server.tar.gz
cd circleup/deploy
python3 prepare.py circleup-example.duckdns.org
nano .env
```

Leave the generated passwords intact. Add these four lines using real values. The frontend address below is an example from the project. Check it against your chosen stable domain.

```dotenv
FRONTEND_ORIGIN=https://microservice-build-sasikalaramesh8473-9538.vercel.app
LIVEKIT_URL=wss://YOUR-PROJECT.livekit.cloud
LIVEKIT_API_KEY=replace_me
LIVEKIT_API_SECRET=replace_me
```

Save with Ctrl+O, Enter, Ctrl+X. Keep .env private and backed up. Never put these server secrets in Vercel. If you plan to use social sign-in, follow [OAuth setup](OAuth.md) and register provider callback URLs on the backend hostname.

## 5. Start the services

Run preparation again **before the first startup** to include the Vercel origin in the Keycloak realm and gateway. Existing realms skip reimport. Use [the deployment guide](Deployment.md) for an existing installation.

```sh
python3 prepare.py circleup-example.duckdns.org
sudo docker compose config --quiet
sudo docker compose --parallel 1 build
sudo docker compose up -d
sudo docker compose ps -a
sudo docker compose logs --tail 30 web gateway keycloak notification-service
```

The serial build reduces memory use. Wait for startup and HTTPS certificate issuance. One-time setup jobs should exit with code 0. If an image lacks ARM support or services restart, check the logs before proceeding. Check memory and storage with `free -h` and `df -h`. Keep backups outside the VM because idle free servers can be reclaimed.

## 6. Connect Vercel

1. From Windows, open `https://circleup-example.duckdns.org/realms/circle/.well-known/openid-configuration` using your actual hostname. Check that the JSON issuer is your HTTPS backend followed by /realms/circle.
2. In Vercel → microservice-build → Settings → Environment Variables, add **VITE_BACKEND_ORIGIN** for Production. Set it to your HTTPS backend, for example `https://circleup-example.duckdns.org`. Omit the trailing slash and /api. This is a public address.
3. Build from the updated repository source with the Vite preset and frontend root directory. Make sure the latest frontend files, including frontend/vercel.json and frontend/src/endpoints.ts, have been committed and pushed to the connected production branch after review. The prebuilt static preview cannot pick up new variables at runtime.
4. Open the stable URL in two browser profiles, register two accounts, join one group, create an event and check the other member's bell. Test a call. If social login is unavailable, use manual signup until provider credentials are configured.

Real-time notifications require an active app connection. Notifications with the site closed require separate Web Push implementation.
