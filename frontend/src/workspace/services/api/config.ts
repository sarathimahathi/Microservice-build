import { backend } from "../../../endpoints";
export const API_CONFIG = { baseUrl: backend, defaultTimeoutMs: 30000 };
export function buildGatewayUrl(path: string, baseUrl: string | null) {
  if (!path.startsWith("/api/v1/")) throw Error("Invalid service path");
  return (baseUrl || backend) + path;
}
