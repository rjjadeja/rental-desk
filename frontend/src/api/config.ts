const base = (import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8081').replace(/\/+$/, '');

export function apiUrl(path = ''): string {
  return `${base}${path}`;
}
