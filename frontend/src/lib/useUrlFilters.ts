import { useSearchParams } from 'react-router';

/** Filters live in the address, so a list can be bookmarked and Back works. */
export function useUrlFilters() {
  const [params, setParams] = useSearchParams();
  const set = (changes: Record<string, string | null>) => {
    setParams(
      (now) => {
        const next = new URLSearchParams(now);
        if (!('page' in changes)) next.delete('page');
        for (const [name, value] of Object.entries(changes)) {
          if (value) next.set(name, value);
          else next.delete(name);
        }
        return next;
      },
      { replace: !('page' in changes) },
    );
  };
  const page = Math.max(0, Number(params.get('page') ?? '1') - 1) || 0;
  return {
    get: (name: string) => params.get(name) ?? '',
    set,
    page,
    setPage: (next: number) => {
      set({ page: next > 0 ? String(next + 1) : '' });
    },
  };
}
