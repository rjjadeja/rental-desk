import { ButtonLink, EmptyState } from '../components/ui';

export function NotFoundScreen() {
  return (
    <EmptyState title="There is no such page" action={<ButtonLink to="/">Go to today</ButtonLink>}>
      The link may be old, or mistyped.
    </EmptyState>
  );
}
