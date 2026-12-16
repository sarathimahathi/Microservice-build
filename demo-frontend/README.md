# CircleUp Studio

This local-only teaching frontend calls the real CircleUp API Gateway. It is plain HTML, CSS, and JavaScript. The small Node server proxies the demo API to port 8080 on localhost so the browser doesn't need CORS changes. No npm install or backend rebuild is needed.

## Start on Windows

1. Start the backend and PostgreSQL using the project README if they are not running.
2. In the project root, run:

```powershell
node .\demo-frontend\server.js
```

3. Open http://127.0.0.1:5173 and click **Run guided demo**. For manual practice, use a fictional account and select a group before sharing sample coordinates. The trace shows HTTP methods, routes, and statuses, without credentials or tokens.

A successful guided run registers two fictional users, creates a group, accepts an invite, shares and stops a sample location, tests role denial, and signs out. It keeps the fictional accounts and group in the development database. It does not read your device location or change admin policy. Do not run this against real data or publish it. Press Ctrl+C in the foreground server terminal to stop the frontend.
