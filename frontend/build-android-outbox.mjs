import { writeFile, mkdir } from "node:fs/promises";
import { join } from "node:path";
import { bundleWorker } from "./vite.config.js";

const output = process.argv[2];
await mkdir(output, { recursive: true });
await writeFile(join(output, "circle-outbox.js"), await bundleWorker());
