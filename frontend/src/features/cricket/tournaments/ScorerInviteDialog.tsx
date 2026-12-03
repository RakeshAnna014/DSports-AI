import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField, Typography } from '@mui/material';
import { ContentCopy } from '@mui/icons-material';
import { getApiError } from '@/api/errors';
import { inviteLink, scorerInvitesApi, type CreatedInvite, type InviteStatus } from '@/api/tournaments';

const stamp = (iso: string) => new Date(iso).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' });
const LABEL: Record<InviteStatus, string> = { ACTIVE: 'Waiting to be used', USED: 'Used', REVOKED: 'Cancelled', EXPIRED: 'Expired' };

/**
 * A link that lets one person score this match. They open it while signed in; it works once and for 48 hours; you can cancel it until it is used.
 * The link is shown only when it is made: it is not stored anywhere we can show it again, so copy it right away.
 */
const ScorerInviteDialog = ({ matchId, title, onClose }: { matchId: string | null; title: string; onClose: () => void }) => {
  const queryClient = useQueryClient();
  const [created, setCreated] = useState<CreatedInvite | null>(null);
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const invites = useQuery({ queryKey: ['scorer-invites', matchId], queryFn: () => scorerInvitesApi.list(matchId as string), enabled: !!matchId });
  const create = useMutation({
    mutationFn: () => scorerInvitesApi.create(matchId as string),
    onSuccess: (invite) => { setCreated(invite); setCopied(false); setError(null); void queryClient.invalidateQueries({ queryKey: ['scorer-invites', matchId] }); },
    onError: (err) => setError(getApiError(err)?.message ?? 'The link could not be made. Please try again.'),
  });
  const revoke = useMutation({
    mutationFn: (inviteId: string) => scorerInvitesApi.revoke(matchId as string, inviteId),
    onSuccess: () => { setError(null); void queryClient.invalidateQueries({ queryKey: ['scorer-invites', matchId] }); },
    onError: (err) => setError(getApiError(err)?.message ?? 'The link could not be cancelled.'),
  });

  const link = created ? inviteLink(created.token) : '';
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(link);
      setCopied(true);
    } catch {
      setCopied(false);
      setError('Your browser would not copy it. Select the link and copy it by hand.');
    }
  };
  const close = () => { setCreated(null); setCopied(false); setError(null); onClose(); };

  return (
    <Dialog open={!!matchId} onClose={close} fullWidth maxWidth="sm" aria-labelledby="invite-title">
      <DialogTitle id="invite-title">Invite a scorer · {title}</DialogTitle>
      <DialogContent dividers>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Make a link and send it to the person who will score this match. They open it while signed in and become a scorer. A link works for one person only and stops working after 48 hours. You can cancel it until it is used.
        </Typography>
        {error && <Alert severity="error" sx={{ mb: 2 }} data-testid="invite-error">{error}</Alert>}

        {created ? (
          <Box sx={{ mb: 2 }} data-testid="invite-created">
            <Alert severity="success" sx={{ mb: 1 }}>The link is ready. Copy it now: it cannot be shown again.</Alert>
            <TextField fullWidth size="small" value={link} slotProps={{ htmlInput: { readOnly: true, 'aria-label': 'Scorer invite link' } }} onFocus={(e) => e.target.select()} />
            <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 1 }}>
              <Button variant="contained" startIcon={<ContentCopy />} onClick={() => void copy()} data-testid="invite-copy">Copy the link</Button>
              {copied && <Typography variant="body2" color="success.main" data-testid="invite-copied">Copied</Typography>}
              <Typography variant="caption" color="text.secondary">Works until {stamp(created.expiresAt)}</Typography>
            </Stack>
          </Box>
        ) : (
          <Button variant="contained" onClick={() => create.mutate()} disabled={create.isPending} data-testid="invite-create" sx={{ mb: 2 }}>{create.isPending ? 'Making the link…' : 'Make an invite link'}</Button>
        )}
        {created && <Button size="small" onClick={() => setCreated(null)} sx={{ mb: 2 }}>Make another link</Button>}

        <Typography variant="subtitle2" gutterBottom>Links made for this match</Typography>
        {invites.data?.length === 0 && <Typography variant="body2" color="text.secondary">None yet.</Typography>}
        <Stack spacing={0.75} data-testid="invite-list">
          {invites.data?.map((i) => (
            <Stack key={i.id} direction="row" spacing={1} alignItems="center" justifyContent="space-between" data-testid="invite-row">
              <Box>
                <Chip size="small" label={LABEL[i.status]} color={i.status === 'ACTIVE' ? 'primary' : i.status === 'USED' ? 'success' : 'default'} />
                <Typography component="span" variant="caption" color="text.secondary" sx={{ ml: 1 }}>
                  {i.status === 'USED' && i.usedAt ? `used ${stamp(i.usedAt)}` : `made ${stamp(i.createdAt)}`}
                </Typography>
              </Box>
              {i.status === 'ACTIVE' && <Button size="small" color="error" onClick={() => revoke.mutate(i.id)} disabled={revoke.isPending} data-testid="invite-revoke">Cancel</Button>}
            </Stack>
          ))}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={close}>Close</Button></DialogActions>
    </Dialog>
  );
};

export default ScorerInviteDialog;
