import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { Alert, Box, Button, MenuItem, Stack, TextField, Typography } from '@mui/material';
import { useNavigate } from 'react-router-dom';
import { tournamentsApi, type TournamentFormat } from '@/api/tournaments';
import { EmptyState } from '@/components/common/States';
import { useAuthStore } from '@/store/authStore';
import { tournamentError } from './tournamentError';

/** Start a tournament: its name, format, the length of each match and the points. Teams and fixtures are added next. There are no entry fees. */
const NewTournamentPage = () => {
  const navigate = useNavigate();
  const { isAuthenticated } = useAuthStore();
  const [name, setName] = useState('');
  const [city, setCity] = useState('');
  const [format, setFormat] = useState<TournamentFormat>('LEAGUE');
  const [overs, setOvers] = useState('10');
  const [ballType, setBallType] = useState<'TENNIS' | 'LEATHER'>('TENNIS');
  const [startsOn, setStartsOn] = useState('');
  const [endsOn, setEndsOn] = useState('');
  const [win, setWin] = useState('2');
  const [tie, setTie] = useState('1');
  const [noResult, setNoResult] = useState('1');
  const [touched, setTouched] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const problems: Record<string, string> = {};
  if (!name.trim()) problems.name = 'Give the tournament a name.';
  const o = Number(overs);
  if (!Number.isInteger(o) || o < 1 || o > 100) problems.overs = 'Enter the overs of each match, from 1 to 100.';
  if (startsOn && endsOn && endsOn < startsOn) problems.endsOn = 'The end cannot be before the start.';
  for (const [key, v] of [['win', win], ['tie', tie], ['noResult', noResult]] as const) {
    const n = Number(v);
    if (!Number.isInteger(n) || n < 0 || n > 10) problems[key] = 'Use a whole number from 0 to 10.';
  }

  const create = useMutation({
    mutationFn: () => tournamentsApi.create({
      name: name.trim(), city: city.trim() || undefined, startsOn: startsOn || undefined, endsOn: endsOn || undefined, format, overs: o, ballType,
      points: { win: Number(win), tie: Number(tie), noResult: Number(noResult) },
    }),
    onSuccess: (t) => navigate(`/tournaments/${t.id}`),
    onError: (err) => setError(tournamentError(err, 'The tournament could not be created. Please try again.')),
  });

  if (!isAuthenticated) {
    return <EmptyState title="Sign in to organise a tournament" body="Anyone can follow a tournament, but organising one needs an account." action={<Button variant="contained" onClick={() => navigate('/login')}>Sign in</Button>} />;
  }
  const show = (key: string) => (touched && problems[key] ? problems[key] : undefined);

  return (
    <Box component="form" noValidate sx={{ maxWidth: 560, mx: 'auto' }} onSubmit={(e) => { e.preventDefault(); setTouched(true); if (Object.keys(problems).length === 0) create.mutate(); }} data-testid="new-tournament">
      <Typography variant="h4" component="h1" gutterBottom>Organise a tournament</Typography>
      <Stack spacing={2}>
        <TextField label="Tournament name" required value={name} onChange={(e) => setName(e.target.value)} error={!!show('name')} helperText={show('name') ?? 'For example: Pune Summer Cup'} slotProps={{ htmlInput: { maxLength: 120 } }} />
        <TextField label="City (optional)" value={city} onChange={(e) => setCity(e.target.value)} slotProps={{ htmlInput: { maxLength: 80 } }} />
        <TextField select label="Format" value={format} onChange={(e) => setFormat(e.target.value as TournamentFormat)}
          helperText={format === 'LEAGUE' ? 'Every team plays every other team once. Points decide the winner.' : 'Teams are knocked out round by round until one is left.'}>
          <MenuItem value="LEAGUE">League</MenuItem>
          <MenuItem value="KNOCKOUT">Knockout</MenuItem>
        </TextField>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <TextField label="Overs in each match" required value={overs} onChange={(e) => setOvers(e.target.value)} error={!!show('overs')} helperText={show('overs')} slotProps={{ htmlInput: { inputMode: 'numeric' } }} fullWidth />
          <TextField select label="Ball" value={ballType} onChange={(e) => setBallType(e.target.value as 'TENNIS' | 'LEATHER')} fullWidth>
            <MenuItem value="TENNIS">Tennis ball</MenuItem>
            <MenuItem value="LEATHER">Leather ball</MenuItem>
          </TextField>
        </Stack>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <TextField label="Starts (optional)" type="date" value={startsOn} onChange={(e) => setStartsOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} fullWidth />
          <TextField label="Ends (optional)" type="date" value={endsOn} onChange={(e) => setEndsOn(e.target.value)} error={!!show('endsOn')} helperText={show('endsOn')} slotProps={{ inputLabel: { shrink: true } }} fullWidth />
        </Stack>
        <Typography variant="subtitle2" sx={{ pt: 1 }}>Points</Typography>
        <Stack direction="row" spacing={2}>
          <TextField label="For a win" value={win} onChange={(e) => setWin(e.target.value)} error={!!show('win')} helperText={show('win')} fullWidth />
          <TextField label="For a tie" value={tie} onChange={(e) => setTie(e.target.value)} error={!!show('tie')} helperText={show('tie')} fullWidth />
          <TextField label="No result" value={noResult} onChange={(e) => setNoResult(e.target.value)} error={!!show('noResult')} helperText={show('noResult')} fullWidth />
        </Stack>
      </Stack>
      {error && <Alert severity="error" sx={{ mt: 2 }} data-testid="new-tournament-error">{error}</Alert>}
      <Stack direction="row" spacing={1} sx={{ mt: 3 }}>
        <Button type="submit" variant="contained" disabled={create.isPending} data-testid="save-tournament">{create.isPending ? 'Creating…' : 'Create the tournament'}</Button>
        <Button onClick={() => navigate('/tournaments')}>Cancel</Button>
      </Stack>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>Next you add the teams and make the fixtures. There are no entry fees.</Typography>
    </Box>
  );
};

export default NewTournamentPage;
