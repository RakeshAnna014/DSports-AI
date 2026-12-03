import { getApiError } from '@/api/errors';

/** What the organiser sees when a change is refused: the server's own sentence (written for people) for a refusal, a plain fallback for anything unexpected. */
export const tournamentError = (err: unknown, fallback: string): string => {
  const api = getApiError(err);
  if (!api) return fallback;
  if (api.status === 401) return 'Your session has ended. Please sign in again.';
  if (api.status === 403) return 'Only the organiser can change this tournament.';
  if (api.status === 404) return 'We could not find that. It may have been removed.';
  if (api.status >= 500) return fallback;
  if (api.validationErrors?.length) return 'Please check the details and try again.';
  return api.message || fallback;
};

export const formatNrr = (value: number | string) => {
  const n = Number(value);
  if (!Number.isFinite(n)) return '0.000';
  return `${n > 0 ? '+' : ''}${n.toFixed(3)}`;
};

export const STATUS_LABEL = { DRAFT: 'Setting up', ONGOING: 'In progress', COMPLETED: 'Finished' } as const;
export const FORMAT_LABEL = { LEAGUE: 'League', KNOCKOUT: 'Knockout' } as const;
