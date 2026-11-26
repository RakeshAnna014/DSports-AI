import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, Paper, Stack, TextField, Typography } from '@mui/material';
import { Inventory2 } from '@mui/icons-material';
import { useNavigate } from 'react-router-dom';
import { isAdmin } from '@/api/venues';
import { catalogManagersApi } from '@/api/catalogManagers';
import { getApiError, getApiErrorMessage } from '@/api/errors';
import { useAuthStore } from '@/store/authStore';
import { EmptyState, ErrorState } from '@/components/common/States';
import type { GroundOwner } from '@/types/venues';

const stamp = (iso: string) => new Date(iso).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' });

/**
 * Who is a catalog manager: staff who add and edit products, photos and prices, and publish or archive them, and nothing else (not payments, orders, users or roles).
 * The server enforces the ADMIN role and refuses to let you give the role to yourself; a removed role also stays in the person's current sign-in until it expires.
 */
const AdminCatalogManagersPage = () => {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { user, isAuthenticated } = useAuthStore();
  const admin = isAuthenticated && isAdmin(user?.roles);
  const [email, setEmail] = useState('');
  const [message, setMessage] = useState<{ severity: 'success' | 'info' | 'warning' | 'error'; text: string } | null>(null);
  const [toRemove, setToRemove] = useState<GroundOwner | null>(null);

  const managers = useQuery({ queryKey: ['catalog-managers'], queryFn: catalogManagersApi.list, enabled: admin });
  const audit = useQuery({ queryKey: ['catalog-manager-audit'], queryFn: catalogManagersApi.audit, enabled: admin });
  const refresh = () => { void queryClient.invalidateQueries({ queryKey: ['catalog-managers'] }); void queryClient.invalidateQueries({ queryKey: ['catalog-manager-audit'] }); };

  const grant = useMutation({
    mutationFn: () => catalogManagersApi.grant(email.trim()),
    onSuccess: (result) => {
      setMessage(result.changed
        ? { severity: 'success', text: `${result.email} is now a catalog manager. They need to sign in again for it to take effect.` }
        : { severity: 'info', text: `${result.email} already is a catalog manager.` });
      setEmail('');
      refresh();
    },
    onError: (err) => {
      const code = getApiError(err)?.code;
      if (code === 'USER_NOT_REGISTERED') setMessage({ severity: 'warning', text: 'Ask them to register first. Nobody has registered with that email.' });
      else if (code === 'CANNOT_CHANGE_OWN_ROLE') setMessage({ severity: 'error', text: 'You cannot give the role to yourself.' });
      else setMessage({ severity: 'error', text: getApiErrorMessage(err, 'The role could not be given.') });
    },
  });
  const remove = useMutation({
    mutationFn: (id: string) => catalogManagersApi.remove(id),
    onSuccess: () => {
      setMessage({ severity: 'success', text: 'The catalog-manager role was removed. Products they added stay as they are.' });
      setToRemove(null);
      refresh();
    },
    onError: (err) => { setMessage({ severity: 'error', text: getApiErrorMessage(err, 'The role could not be removed.') }); setToRemove(null); },
  });

  if (!admin) {
    return <EmptyState icon={<Inventory2 sx={{ fontSize: 56 }} />} title="Administrators only" body="This area is for administrators." action={<Button variant="contained" onClick={() => navigate('/')}>Home</Button>} />;
  }
  return (
    <Box>
      <Typography variant="h3" component="h1">Catalog managers</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        A catalog manager can add and edit products, upload photos, set prices and starting stock, and publish or archive products. They cannot see payments, orders or users,
        and cannot give anyone a role. Give the role to someone who has already registered.
      </Typography>

      <Stack component="form" direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }}
        onSubmit={(e) => { e.preventDefault(); if (email.trim()) grant.mutate(); }}>
        <TextField size="small" label="Email of a registered user" type="email" value={email} onChange={(e) => setEmail(e.target.value)} sx={{ minWidth: 300 }} inputProps={{ maxLength: 254 }} />
        <Button type="submit" variant="contained" disabled={!email.trim() || grant.isPending} data-testid="grant-manager">Make catalog manager</Button>
      </Stack>
      {message && <Alert severity={message.severity} sx={{ mb: 2 }} onClose={() => setMessage(null)} data-testid="managers-message">{message.text}</Alert>}

      {managers.isError && <ErrorState body="We couldn't load the catalog managers." onRetry={() => void managers.refetch()} />}
      {managers.data?.length === 0 && <EmptyState icon={<Inventory2 sx={{ fontSize: 56 }} />} title="No catalog managers yet" body="Enter the email of a registered user above." />}
      <Stack spacing={1} sx={{ mb: 3 }}>
        {managers.data?.map((m) => (
          <Paper key={m.id} variant="outlined" sx={{ p: 1.5 }} data-testid="manager-row">
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Box>
                <Typography variant="body1" fontWeight={700}>{m.email}</Typography>
                <Typography variant="caption" color="text.secondary">{m.firstName} {m.lastName}{m.grantedAt ? ` · made catalog manager ${stamp(m.grantedAt)}` : ''}</Typography>
              </Box>
              <Button size="small" color="error" onClick={() => setToRemove(m)} data-testid="remove-manager">Remove role</Button>
            </Stack>
          </Paper>
        ))}
      </Stack>

      <Typography variant="h6" sx={{ mb: 1 }}>Audit log</Typography>
      {audit.data?.length === 0 && <Typography variant="body2" color="text.secondary">Nothing recorded yet.</Typography>}
      <Stack spacing={0.5} data-testid="manager-audit">
        {audit.data?.map((a) => (
          <Typography key={a.id} variant="body2" color="text.secondary">
            {stamp(a.occurredAt)} · {a.action === 'GRANTED' ? 'Role given to' : 'Role removed from'} <b>{a.targetEmail}</b> by {a.actorId === user?.userId ? 'you' : a.actorId.slice(0, 8)}
          </Typography>
        ))}
      </Stack>

      <Dialog open={!!toRemove} onClose={() => setToRemove(null)}>
        <DialogTitle>Remove the catalog-manager role?</DialogTitle>
        <DialogContent>
          <DialogContentText>
            {toRemove?.email} will no longer be able to manage products. Products they added stay as they are. Their current sign-in keeps the role for up to 15 minutes.
          </DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setToRemove(null)}>Keep role</Button>
          <Button color="error" variant="contained" disabled={remove.isPending} onClick={() => toRemove && remove.mutate(toRemove.id)} data-testid="confirm-remove-manager">Remove role</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
};

export default AdminCatalogManagersPage;
