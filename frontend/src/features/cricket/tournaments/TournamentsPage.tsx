import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Card, CardActionArea, CardContent, Chip, Skeleton, Stack, TextField, Typography } from '@mui/material';
import { EmojiEventsOutlined } from '@mui/icons-material';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { tournamentsApi, type TournamentSummary } from '@/api/tournaments';
import { EmptyState, ErrorState } from '@/components/common/States';
import { useAuthStore } from '@/store/authStore';
import { FORMAT_LABEL, STATUS_LABEL } from './tournamentError';

const dates = (t: TournamentSummary) => [t.startsOn, t.endsOn].filter(Boolean).map((d) => new Date(`${d}T00:00:00`).toLocaleDateString('en-GB', { dateStyle: 'medium' })).join(' to ');

const TournamentCard = ({ t }: { t: TournamentSummary }) => (
  <Card variant="outlined" data-testid="tournament-card">
    <CardActionArea component={RouterLink} to={`/tournaments/${t.id}`}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
          <Typography variant="h6" component="h2">{t.name}</Typography>
          <Chip size="small" label={STATUS_LABEL[t.status]} color={t.status === 'ONGOING' ? 'primary' : t.status === 'COMPLETED' ? 'success' : 'default'} />
        </Stack>
        <Typography variant="body2" color="text.secondary">
          {[FORMAT_LABEL[t.format], `${t.overs} overs`, `${t.teamCount} team${t.teamCount === 1 ? '' : 's'}`, t.city, dates(t)].filter(Boolean).join(' · ')}
        </Typography>
      </CardContent>
    </CardActionArea>
  </Card>
);

/** Tournaments for anyone to browse (by city), and the ones the signed-in person organises. */
const TournamentsPage = () => {
  const navigate = useNavigate();
  const { isAuthenticated } = useAuthStore();
  const [typed, setTyped] = useState('');
  const [city, setCity] = useState('');
  useEffect(() => {
    const wait = setTimeout(() => setCity(typed.trim()), 400);
    return () => clearTimeout(wait);
  }, [typed]);

  const all = useQuery({ queryKey: ['tournaments', city], queryFn: () => tournamentsApi.list({ city: city || undefined, size: 50 }) });
  const mine = useQuery({ queryKey: ['tournaments-mine'], queryFn: tournamentsApi.mine, enabled: isAuthenticated });

  return (
    <Box sx={{ maxWidth: 720, mx: 'auto' }} data-testid="tournaments-page">
      <Stack direction="row" justifyContent="space-between" alignItems="center" spacing={1} sx={{ mb: 0.5 }}>
        <Typography variant="h4" component="h1">Tournaments</Typography>
        <Button variant="contained" onClick={() => navigate(isAuthenticated ? '/tournaments/new' : '/login')} data-testid="create-tournament">Organise a tournament</Button>
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Leagues and knockouts with fixtures, a points table, leaders and awards. Anyone can follow one.</Typography>

      {isAuthenticated && (mine.data?.length ?? 0) > 0 && (
        <Box sx={{ mb: 3 }} data-testid="my-tournaments">
          <Typography variant="h6" component="h2" sx={{ mb: 1 }}>Tournaments I organise</Typography>
          <Stack spacing={1.5}>{mine.data?.map((t) => <TournamentCard key={t.id} t={t} />)}</Stack>
        </Box>
      )}

      <Typography variant="h6" component="h2" sx={{ mb: 1 }}>All tournaments</Typography>
      <TextField size="small" fullWidth label="City" value={typed} onChange={(e) => setTyped(e.target.value)} sx={{ mb: 2 }} slotProps={{ htmlInput: { maxLength: 80 } }} />
      {all.isError && <ErrorState body="We couldn't load the tournaments." onRetry={() => void all.refetch()} />}
      {all.isLoading && <Skeleton variant="rounded" height={90} />}
      {all.isSuccess && all.data.length === 0 && (
        <EmptyState icon={<EmojiEventsOutlined sx={{ fontSize: 56 }} />} title={city ? `No tournaments in ${city}` : 'No tournaments yet'} body="Organise the first one, or try another city." />
      )}
      <Stack spacing={1.5}>{all.data?.map((t) => <TournamentCard key={t.id} t={t} />)}</Stack>
    </Box>
  );
};

export default TournamentsPage;
