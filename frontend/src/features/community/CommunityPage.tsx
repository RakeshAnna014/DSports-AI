import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Skeleton, Stack, Tab, Tabs, TextField, Typography,
} from '@mui/material';
import { PeopleOutline } from '@mui/icons-material';
import { Link as RouterLink } from 'react-router-dom';
import { getApiError } from '@/api/errors';
import { communityApi, KIND_LABEL, REASON_LABEL, type FeedItem, type MyPost, type Post, type PostKind, type ReportReason } from '@/api/community';
import { EmptyState, ErrorState } from '@/components/common/States';
import { useAuthStore } from '@/store/authStore';

const when = (d: string) => new Date(`${d}T00:00:00`).toLocaleDateString('en-GB', { dateStyle: 'medium' });
const KINDS = Object.keys(KIND_LABEL) as PostKind[];

/** What the person sees when the server refuses: the server's own sentence (it is written for people), a plain fallback for anything unexpected. */
export const communityError = (err: unknown, fallback: string): string => {
  const api = getApiError(err);
  if (!api) return fallback;
  if (api.status === 401) return 'Please sign in first.';
  if (api.status === 429) return api.message || 'Too many requests. Please wait a minute.';
  if (api.status >= 500) return fallback;
  return api.message || fallback;
};

const NEVER_SHARE = 'Do not put phone numbers, e-mail addresses or links here. People answer through DSports.';

const PostForm = ({ onDone }: { onDone: () => void }) => {
  const qc = useQueryClient();
  const [form, setForm] = useState({ kind: 'OPPONENT' as PostKind, sport: 'Cricket', city: '', playDate: '', authorName: '', note: '' });
  const [error, setError] = useState<string | null>(null);
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }));
  const create = useMutation({
    mutationFn: () => communityApi.create({ ...form, note: form.note.trim() || undefined }),
    onSuccess: () => { setError(null); void qc.invalidateQueries({ queryKey: ['community'] }); onDone(); },
    onError: (e) => setError(communityError(e, 'We could not post that. Please try again.')),
  });
  const ready = form.city.trim() && form.playDate && form.authorName.trim() && form.sport.trim();
  return (
    <Card variant="outlined" sx={{ mb: 3 }} data-testid="post-form"><CardContent>
      <Typography variant="h6" component="h2" sx={{ mb: 1 }}>Post what you are looking for</Typography>
      <Stack spacing={1.5}>
        <TextField select size="small" label="I am looking for" value={form.kind} onChange={set('kind')} inputProps={{ 'data-testid': 'post-kind' }}>
          {KINDS.map((k) => <MenuItem key={k} value={k}>{KIND_LABEL[k]}</MenuItem>)}
        </TextField>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
          <TextField size="small" fullWidth label="City" value={form.city} onChange={set('city')} slotProps={{ htmlInput: { maxLength: 60, 'data-testid': 'post-city' } }} />
          <TextField size="small" fullWidth label="Sport" value={form.sport} onChange={set('sport')} slotProps={{ htmlInput: { maxLength: 30 } }} />
          <TextField size="small" fullWidth type="date" label="Day" value={form.playDate} onChange={set('playDate')} slotProps={{ inputLabel: { shrink: true }, htmlInput: { 'data-testid': 'post-date' } }} />
        </Stack>
        <TextField size="small" label="Your name (shown on the post)" value={form.authorName} onChange={set('authorName')} slotProps={{ htmlInput: { maxLength: 40, 'data-testid': 'post-name' } }} />
        <TextField size="small" multiline minRows={2} label="Note (optional)" value={form.note} onChange={set('note')} helperText={`${NEVER_SHARE} ${form.note.length}/300`}
          slotProps={{ htmlInput: { maxLength: 300, 'data-testid': 'post-note' } }} />
        {error && <Alert severity="error" role="alert" data-testid="post-error">{error}</Alert>}
        <Box><Button variant="contained" disabled={!ready || create.isPending} onClick={() => create.mutate()} data-testid="post-submit">Post</Button></Box>
      </Stack>
    </CardContent></Card>
  );
};

const RespondDialog = ({ post, onClose }: { post: Post; onClose: () => void }) => {
  const qc = useQueryClient();
  const [name, setName] = useState('');
  const [message, setMessage] = useState('');
  const [error, setError] = useState<string | null>(null);
  const send = useMutation({
    mutationFn: () => communityApi.respond(post.id, { name, message: message.trim() || undefined }),
    onSuccess: () => { void qc.invalidateQueries({ queryKey: ['community'] }); onClose(); },
    onError: (e) => setError(communityError(e, 'We could not send that. Please try again.')),
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs" aria-labelledby="respond-title">
      <DialogTitle id="respond-title">I am interested</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>Only {post.authorName} will see your name and note. It is not a chat. {NEVER_SHARE}</Typography>
        <Stack spacing={1.5}>
          <TextField size="small" autoFocus label="Your name" value={name} onChange={(e) => setName(e.target.value)} slotProps={{ htmlInput: { maxLength: 40, 'data-testid': 'respond-name' } }} />
          <TextField size="small" multiline minRows={2} label="Short note (optional)" value={message} onChange={(e) => setMessage(e.target.value)} helperText={`${message.length}/140`}
            slotProps={{ htmlInput: { maxLength: 140, 'data-testid': 'respond-note' } }} />
          {error && <Alert severity="error" role="alert">{error}</Alert>}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={!name.trim() || send.isPending} onClick={() => send.mutate()} data-testid="respond-send">Send</Button></DialogActions>
    </Dialog>
  );
};

const ReportDialog = ({ post, onClose }: { post: Post; onClose: () => void }) => {
  const [reason, setReason] = useState<ReportReason>('SPAM');
  const [detail, setDetail] = useState('');
  const [error, setError] = useState<string | null>(null);
  const send = useMutation({
    mutationFn: () => communityApi.report(post.id, { reason, detail: detail.trim() || undefined }),
    onSuccess: onClose,
    onError: (e) => setError(communityError(e, 'We could not send the report. Please try again.')),
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs" aria-labelledby="report-title">
      <DialogTitle id="report-title">Report this post</DialogTitle>
      <DialogContent>
        <Stack spacing={1.5} sx={{ pt: 0.5 }}>
          <TextField select size="small" label="Why" value={reason} onChange={(e) => setReason(e.target.value as ReportReason)} inputProps={{ 'data-testid': 'report-reason' }}>
            {(Object.keys(REASON_LABEL) as ReportReason[]).map((r) => <MenuItem key={r} value={r}>{REASON_LABEL[r]}</MenuItem>)}
          </TextField>
          <TextField size="small" multiline minRows={2} label="Anything we should know (optional)" value={detail} onChange={(e) => setDetail(e.target.value)} slotProps={{ htmlInput: { maxLength: 200 } }} />
          {error && <Alert severity="error" role="alert">{error}</Alert>}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" color="error" disabled={send.isPending} onClick={() => send.mutate()} data-testid="report-send">Report</Button></DialogActions>
    </Dialog>
  );
};

const PostCard = ({ post, signedIn }: { post: Post; signedIn: boolean }) => {
  const [dialog, setDialog] = useState<'respond' | 'report' | null>(null);
  return (
    <Card variant="outlined" data-testid="post-card"><CardContent>
      <Stack direction="row" justifyContent="space-between" spacing={1} alignItems="flex-start">
        <Typography variant="subtitle1" component="h3" sx={{ fontWeight: 700 }}>Looking for {KIND_LABEL[post.kind].toLowerCase()}</Typography>
        <Chip size="small" label={`${post.sport} · ${post.city}`} />
      </Stack>
      <Typography variant="body2" color="text.secondary">{when(post.playDate)} · posted by {post.authorName}</Typography>
      {post.note && <Typography variant="body2" sx={{ mt: 1, whiteSpace: 'pre-wrap' }}>{post.note}</Typography>}
      <Stack direction="row" spacing={1} sx={{ mt: 1.5 }} alignItems="center">
        {post.mine ? <Chip size="small" color="primary" label={`Your post · ${post.responses} response${post.responses === 1 ? '' : 's'}`} />
          : !signedIn ? <Button size="small" component={RouterLink} to="/login">Sign in to respond</Button>
          : post.responded ? <Chip size="small" label="You responded" />
          : <Button size="small" variant="outlined" onClick={() => setDialog('respond')} data-testid="respond-open">I am interested</Button>}
        {signedIn && !post.mine && <Button size="small" color="inherit" onClick={() => setDialog('report')} data-testid="report-open">Report</Button>}
      </Stack>
      {dialog === 'respond' && <RespondDialog post={post} onClose={() => setDialog(null)} />}
      {dialog === 'report' && <ReportDialog post={post} onClose={() => setDialog(null)} />}
    </CardContent></Card>
  );
};

const Browse = ({ signedIn }: { signedIn: boolean }) => {
  const [kind, setKind] = useState<PostKind | ''>('');
  const [city, setCity] = useState('');
  const posts = useQuery({ queryKey: ['community', 'posts', kind, city.trim()], queryFn: () => communityApi.browse({ kind: kind || undefined, city: city.trim() || undefined }) });
  const [showForm, setShowForm] = useState(false);
  return (
    <Box>
      {signedIn ? (showForm ? <PostForm onDone={() => setShowForm(false)} /> : <Button variant="contained" sx={{ mb: 2 }} onClick={() => setShowForm(true)} data-testid="post-new">Post what you are looking for</Button>)
        : <Alert severity="info" sx={{ mb: 2 }}>Anyone can read the posts. <RouterLink to="/login">Sign in</RouterLink> to post or respond.</Alert>}
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }}>
        <TextField select size="small" label="Looking for" value={kind} onChange={(e) => setKind(e.target.value as PostKind | '')} sx={{ minWidth: 180 }} inputProps={{ 'data-testid': 'filter-kind' }}>
          <MenuItem value="">Anything</MenuItem>
          {KINDS.map((k) => <MenuItem key={k} value={k}>{KIND_LABEL[k]}</MenuItem>)}
        </TextField>
        <TextField size="small" label="City" value={city} onChange={(e) => setCity(e.target.value)} slotProps={{ htmlInput: { maxLength: 60, 'data-testid': 'filter-city' } }} />
      </Stack>
      {posts.isError && <ErrorState body="We couldn't load the posts." onRetry={() => void posts.refetch()} />}
      {posts.isLoading && <Skeleton variant="rounded" height={100} />}
      {posts.isSuccess && posts.data.length === 0 && <EmptyState icon={<PeopleOutline sx={{ fontSize: 56 }} />} title="No open posts" body="Be the first to post, or try another city." />}
      <Stack spacing={1.5}>{posts.data?.map((p) => <PostCard key={p.id} post={p} signedIn={signedIn} />)}</Stack>
    </Box>
  );
};

const MyPosts = () => {
  const qc = useQueryClient();
  const mine = useQuery({ queryKey: ['community', 'mine'], queryFn: communityApi.mine });
  const close = useMutation({ mutationFn: communityApi.close, onSuccess: () => void qc.invalidateQueries({ queryKey: ['community'] }) });
  if (mine.isError) return <ErrorState body="We couldn't load your posts." onRetry={() => void mine.refetch()} />;
  if (!mine.data) return <Skeleton variant="rounded" height={100} />;
  if (mine.data.length === 0) return <EmptyState title="You have no posts" body="Post what you are looking for and the answers appear here." />;
  return (
    <Stack spacing={1.5} data-testid="my-posts">
      {mine.data.map((m: MyPost) => (
        <Card key={m.post.id} variant="outlined" data-testid="my-post"><CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="flex-start">
            <Typography sx={{ fontWeight: 700 }}>Looking for {KIND_LABEL[m.post.kind].toLowerCase()} · {m.post.city} · {when(m.post.playDate)}</Typography>
            <Chip size="small" label={m.post.status === 'ACTIVE' ? 'Open' : m.post.status === 'CLOSED' ? 'Closed' : 'Hidden by a moderator'} color={m.post.status === 'ACTIVE' ? 'success' : 'default'} />
          </Stack>
          {m.responses.length === 0 ? <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>No responses yet.</Typography>
            : <Stack spacing={0.5} sx={{ mt: 1 }}>{m.responses.map((r) => <Typography key={r.name + r.at} variant="body2" data-testid="response"><strong>{r.name}</strong>{r.message ? `: ${r.message}` : ''}</Typography>)}</Stack>}
          {m.post.status === 'ACTIVE' && <Button size="small" sx={{ mt: 1 }} onClick={() => close.mutate(m.post.id)} data-testid="close-post">Close this post</Button>}
        </CardContent></Card>
      ))}
    </Stack>
  );
};

const FeedList = () => {
  const qc = useQueryClient();
  const feed = useQuery({ queryKey: ['community', 'feed'], queryFn: communityApi.feed });
  const follows = useQuery({ queryKey: ['community', 'follows'], queryFn: communityApi.follows });
  const unfollow = useMutation({ mutationFn: ({ type, id }: { type: 'TEAM' | 'PLAYER'; id: string }) => communityApi.unfollow(type, id), onSuccess: () => void qc.invalidateQueries({ queryKey: ['community'] }) });
  if (feed.isError) return <ErrorState body="We couldn't load your feed." onRetry={() => void feed.refetch()} />;
  if (!feed.data) return <Skeleton variant="rounded" height={100} />;
  return (
    <Box data-testid="feed">
      {(follows.data?.length ?? 0) > 0 && (
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
          {follows.data?.map((f) => <Chip key={f.type + f.targetId} label={f.name ?? 'Unknown'} onDelete={() => unfollow.mutate({ type: f.type, id: f.targetId })} data-testid="followed" />)}
        </Stack>
      )}
      {feed.data.length === 0 && <EmptyState title="Nothing here yet" body="Follow teams from a tournament table. Their finished matches and posts show up here." />}
      <Stack spacing={1.5}>
        {feed.data.map((i: FeedItem, n) => i.type === 'RESULT'
          ? <Card key={`r${i.matchId}`} variant="outlined" data-testid="feed-result"><CardContent><Typography variant="body2" color="text.secondary">Result</Typography>
              <Typography>{i.text}</Typography>{i.matchId && <Button size="small" component={RouterLink} to={`/m/${i.matchId}`}>Scorecard</Button>}</CardContent></Card>
          : i.post && <PostCard key={`p${i.post.id}${n}`} post={i.post} signedIn />)}
      </Stack>
    </Box>
  );
};

/** Looking-for posts anyone can read, the signed-in person's own posts and answers, and a feed from the teams and players they follow. No messaging. */
const CommunityPage = () => {
  const { isAuthenticated } = useAuthStore();
  const [tab, setTab] = useState(0);
  return (
    <Box sx={{ maxWidth: 720, mx: 'auto' }} data-testid="community-page">
      <Typography variant="h4" component="h1">Community</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Find a player, an opponent, an umpire or a scorer for your match. Answers are one short note that only the poster can read.</Typography>
      {isAuthenticated && (
        <Tabs value={tab} onChange={(_, v: number) => setTab(v)} sx={{ mb: 2 }} aria-label="Community sections">
          <Tab label="Looking" data-testid="tab-looking" /><Tab label="My posts" data-testid="tab-mine" /><Tab label="Feed" data-testid="tab-feed" />
        </Tabs>
      )}
      {(!isAuthenticated || tab === 0) && <Browse signedIn={isAuthenticated} />}
      {isAuthenticated && tab === 1 && <MyPosts />}
      {isAuthenticated && tab === 2 && <FeedList />}
    </Box>
  );
};

export default CommunityPage;
