import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, Typography } from '@mui/material';
import { SportsCricket } from '@mui/icons-material';
import { Link as RouterLink, useLocation, useNavigate } from 'react-router-dom';
import { getApiError } from '@/api/errors';
import { scorerInvitesApi, tokenFromHash } from '@/api/tournaments';
import { useAuthStore } from '@/store/authStore';

/**
 * The page an invite link opens. The secret is in the part of the address after # (so it is never sent to a server by the browser), and is used only when the person presses the button.
 * It needs a sign-in; every kind of bad link (used, expired, cancelled, never existed) gets the same message.
 */
const ScorerInvitePage = () => {
  const { hash } = useLocation();
  const navigate = useNavigate();
  const { isAuthenticated } = useAuthStore();
  const token = tokenFromHash(hash);
  const [error, setError] = useState<{ gone: boolean; text: string } | null>(null);

  const redeem = useMutation({
    mutationFn: () => scorerInvitesApi.redeem(token as string),
    onSuccess: () => setError(null),
    onError: (err) => {
      const api = getApiError(err);
      if (api?.status === 410) setError({ gone: true, text: 'This invite link is no longer valid. Ask for a new one.' });
      else if (api?.status === 409) setError({ gone: false, text: 'You can already score this match, so the link was not used.' });
      else setError({ gone: false, text: 'We could not use the link. Please try again.' });
    },
  });

  if (!token) {
    return (
      <Box sx={{ maxWidth: 520, mx: 'auto', textAlign: 'center', py: 6 }} data-testid="invite-bad">
        <SportsCricket sx={{ fontSize: 56, color: 'text.disabled' }} />
        <Typography variant="h5" component="h1" sx={{ mt: 1 }}>This link is not complete</Typography>
        <Typography color="text.secondary" sx={{ mt: 1 }}>Open the whole link you were sent, or ask the organiser for a new one.</Typography>
      </Box>
    );
  }

  if (redeem.isSuccess) {
    const match = redeem.data;
    return (
      <Box sx={{ maxWidth: 520, mx: 'auto', textAlign: 'center', py: 6 }} data-testid="invite-accepted">
        <SportsCricket sx={{ fontSize: 56, color: 'success.main' }} />
        <Typography variant="h5" component="h1" sx={{ mt: 1 }}>You can now score this match</Typography>
        <Typography color="text.secondary" sx={{ mt: 1 }}>{match.teamA} vs {match.teamB}</Typography>
        <Stack direction="row" spacing={1} justifyContent="center" sx={{ mt: 3 }}>
          <Button variant="contained" component={RouterLink} to={`/matches/${match.matchId}/setup`} data-testid="invite-open-setup">Set up the match</Button>
          <Button variant="outlined" component={RouterLink} to={`/matches/${match.matchId}/score`} data-testid="invite-open-score">Open the scorer</Button>
        </Stack>
      </Box>
    );
  }

  return (
    <Box sx={{ maxWidth: 520, mx: 'auto', textAlign: 'center', py: 6 }} data-testid="invite-page">
      <SportsCricket sx={{ fontSize: 56, color: 'primary.main' }} />
      <Typography variant="h5" component="h1" sx={{ mt: 1 }}>You have been invited to score a match</Typography>
      <Typography color="text.secondary" sx={{ mt: 1 }}>Accept to become a scorer of that match. The link works once.</Typography>
      {!isAuthenticated ? (
        <>
          <Alert severity="info" sx={{ mt: 3, textAlign: 'left' }}>Sign in first, then open this same link again.</Alert>
          <Button variant="contained" sx={{ mt: 2 }} onClick={() => navigate('/login')} data-testid="invite-signin">Sign in</Button>
        </>
      ) : (
        <>
          {error && <Alert severity={error.gone ? 'warning' : 'error'} sx={{ mt: 3, textAlign: 'left' }} data-testid="invite-problem">{error.text}</Alert>}
          <Button variant="contained" size="large" sx={{ mt: 3 }} disabled={redeem.isPending || error?.gone === true} onClick={() => redeem.mutate()} data-testid="invite-accept">
            {redeem.isPending ? 'Accepting…' : 'Accept and become a scorer'}
          </Button>
        </>
      )}
    </Box>
  );
};

export default ScorerInvitePage;
