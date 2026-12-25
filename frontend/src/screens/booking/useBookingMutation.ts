import { useMutation, useQueryClient } from '@tanstack/react-query';
import { queries, STOCK_KEYS } from '../../api/queries';
import type { BookingDetail } from '../../api/types';
import { useToast } from '../../components/feedback';

/** Every change of a booking answers with the whole booking, which replaces the one on screen. */
export function useBookingMutation<V = void>(
  bookingId: string,
  run: (values: V) => Promise<BookingDetail>,
  done: string,
  onDone?: () => void,
) {
  const queryClient = useQueryClient();
  const toast = useToast();
  return useMutation({
    mutationFn: run,
    onSuccess: (booking) => {
      queryClient.setQueryData(queries.booking(bookingId).queryKey, booking);
      for (const key of STOCK_KEYS) {
        void queryClient.invalidateQueries({
          queryKey: [key],
          predicate: (query) => query.queryKey[1] !== 'one',
        });
      }
      toast(done);
      onDone?.();
    },
  });
}
