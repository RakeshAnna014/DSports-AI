import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Card, CardContent, Chip, Skeleton, Stack, TextField, Typography } from '@mui/material';
import { communityApi, KIND_LABEL, REASON_LABEL, type ReportedPost } from '@/api/community';
import { EmptyState, ErrorState } from '@/components/common/States';
import { communityError } from './CommunityPage';

const Row = ({ item }: { item: ReportedPost }) => {
  const qc = useQueryClient();
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | null>(null);
  const done = () => { setError(null); void qc.invalidateQueries({ queryKey: ['community-admin'] }); };
  const hide = useMutation({ mutationFn: () => communityApi.admin.hide(item.post.id, reason.trim()), onSuccess: done, onError: (e) => setError(communityError(e, 'We could not hide that post.')) });
  const unhide = useMutation({ mutationFn: () => communityApi.admin.unhide(item.post.id), onSuccess: done, onError: (e) => setError(communityError(e, 'We could not restore that post.')) });
  const hidden = item.post.status === 'HIDDEN';
  return (
    <Card variant="outlined" data-testid="reported-post"><CardContent>
      <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
        <Typography sx={{ fontWeight: 700 }}>Looking for {KIND_LABEL[item.post.kind].toLowerCase()} · {item.post.city} · {item.post.playDate} · by {item.post.authorName}</Typography>
        <Chip size="small" label={hidden ? 'Hidden' : item.post.status === 'CLOSED' ? 'Closed' : 'Visible'} color={hidden ? 'warning' : 'default'} />
      </Stack>
      {item.post.note && <Typography variant="body2" sx={{ mt: 0.5, whiteSpace: 'pre-wrap' }}>{item.post.note}</Typography>}
      <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>{item.reports} report{item.reports === 1 ? '' : 's'}{item.hiddenReason ? ` · ${item.hiddenReason}` : ''}</Typography>
      <Stack component="ul" sx={{ m: 0, pl: 2 }}>{item.lines.map((l, i) => <li key={i}><Typography variant="body2">{REASON_LABEL[l.reason]}{l.detail ? `: ${l.detail}` : ''}</Typography></li>)}</Stack>
      {error && <Alert severity="error" role="alert" sx={{ mt: 1 }}>{error}</Alert>}
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ mt: 1.5 }} alignItems={{ sm: 'center' }}>
        {hidden ? <Button variant="outlined" onClick={() => unhide.mutate()} disabled={unhide.isPending} data-testid="unhide">Restore</Button> : (
          <>
            <TextField size="small" label="Reason (kept with the post)" value={reason} onChange={(e) => setReason(e.target.value)} slotProps={{ htmlInput: { maxLength: 200, 'data-testid': 'hide-reason' } }} sx={{ flex: 1 }} />
            <Button variant="contained" color="warning" disabled={reason.trim().length < 3 || hide.isPending} onClick={() => hide.mutate()} data-testid="hide">Hide</Button>
          </>
        )}
      </Stack>
    </CardContent></Card>
  );
};

/** Reported posts for admins. Reporters are not identified. Three different reporters hide a post until someone here looks at it. */
const AdminCommunityPage = () => {
  const reports = useQuery({ queryKey: ['community-admin'], queryFn: communityApi.admin.reports });
  return (
    <Box sx={{ maxWidth: 760, mx: 'auto' }} data-testid="admin-community-page">
      <Typography variant="h4" component="h1" sx={{ mb: 2 }}>Reported posts</Typography>
      {reports.isError && <ErrorState body="We couldn't load the reports." onRetry={() => void reports.refetch()} />}
      {reports.isLoading && <Skeleton variant="rounded" height={100} />}
      {reports.isSuccess && reports.data.length === 0 && <EmptyState title="Nothing reported" body="Posts that people report appear here." />}
      <Stack spacing={1.5}>{reports.data?.map((r) => <Row key={r.post.id} item={r} />)}</Stack>
    </Box>
  );
};

export default AdminCommunityPage;
