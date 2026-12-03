import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, MenuItem, Paper, Stack, TextField, Typography } from '@mui/material';
import { cricketApi } from '@/api/cricket';
import { tournamentsApi, type Tournament } from '@/api/tournaments';
import { tournamentError } from './tournamentError';

/**
 * The organiser's console: change the details, add and remove teams while the tournament is being set up, make the fixtures, and move a knockout to its next round
 * (or finish a league). Every button is also checked by the server, which lets only the organiser through.
 */
const OrganisePanel = ({ tournament }: { tournament: Tournament }) => {
  const queryClient = useQueryClient();
  const [message, setMessage] = useState<{ severity: 'success' | 'error'; text: string } | null>(null);
  const [name, setName] = useState(tournament.name);
  const [city, setCity] = useState(tournament.city ?? '');
  const [startsOn, setStartsOn] = useState(tournament.startsOn ?? '');
  const [endsOn, setEndsOn] = useState(tournament.endsOn ?? '');
  const [teamId, setTeamId] = useState('');
  const [teamCode, setTeamCode] = useState('');
  const [confirmGenerate, setConfirmGenerate] = useState(false);

  const draft = tournament.status === 'DRAFT';
  const myTeams = useQuery({ queryKey: ['my-teams'], queryFn: cricketApi.teams.mine, enabled: draft });
  const inside = new Set(tournament.teams.map((t) => t.teamId));
  const available = (myTeams.data ?? []).filter((t) => !inside.has(t.id) && t.status !== 'ARCHIVED');

  const refresh = () => {
    for (const key of ['tournament', 'tournament-fixtures', 'tournament-table', 'tournament-leaders', 'tournament-awards', 'tournaments', 'tournaments-mine']) void queryClient.invalidateQueries({ queryKey: [key] });
  };
  const run = <T,>(work: () => Promise<T>, done: string, fallback: string, after?: () => void) => ({
    mutationFn: work,
    onSuccess: () => { setMessage({ severity: 'success', text: done }); after?.(); refresh(); },
    onError: (err: unknown) => setMessage({ severity: 'error', text: tournamentError(err, fallback) }),
  });

  const save = useMutation(run(() => tournamentsApi.update(tournament.id, { name: name.trim(), city: city.trim() || undefined, startsOn: startsOn || undefined, endsOn: endsOn || undefined, expectedVersion: tournament.version }),
    'The details are saved.', 'The details could not be saved.'));
  const add = useMutation(run(() => tournamentsApi.addTeam(tournament.id, teamId), 'The team is in.', 'The team could not be added.', () => setTeamId('')));
  const addByCode = useMutation(run(() => tournamentsApi.addTeam(tournament.id, teamCode.trim()), 'The team is in.', 'That team code did not work. Check it and try again.', () => setTeamCode('')));
  const removeTeam = useMutation({
    mutationFn: (id: string) => tournamentsApi.removeTeam(tournament.id, id),
    onSuccess: () => { setMessage({ severity: 'success', text: 'The team is out.' }); refresh(); },
    onError: (err: unknown) => setMessage({ severity: 'error', text: tournamentError(err, 'The team could not be removed.') }),
  });
  const generate = useMutation(run(() => tournamentsApi.generate(tournament.id), 'The fixtures are made. Each one is a match you can set up and score.', 'The fixtures could not be made.', () => setConfirmGenerate(false)));
  const next = useMutation(run(() => tournamentsApi.nextRound(tournament.id), 'Done.', 'The next round could not be made.'));
  const complete = useMutation(run(() => tournamentsApi.complete(tournament.id), 'The tournament is finished.', 'The tournament could not be finished.'));

  return (
    <Box data-testid="organise-panel">
      {message && <Alert severity={message.severity} sx={{ mb: 2 }} onClose={() => setMessage(null)} data-testid="organise-message">{message.text}</Alert>}

      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Typography variant="subtitle1" fontWeight={700} gutterBottom>Details</Typography>
        <Stack spacing={1.5}>
          <TextField size="small" label="Name" value={name} onChange={(e) => setName(e.target.value)} slotProps={{ htmlInput: { maxLength: 120 } }} />
          <TextField size="small" label="City" value={city} onChange={(e) => setCity(e.target.value)} slotProps={{ htmlInput: { maxLength: 80 } }} />
          <Stack direction="row" spacing={1.5}>
            <TextField size="small" type="date" label="Starts" value={startsOn} onChange={(e) => setStartsOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} fullWidth />
            <TextField size="small" type="date" label="Ends" value={endsOn} onChange={(e) => setEndsOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} fullWidth />
          </Stack>
          <Box><Button variant="outlined" onClick={() => save.mutate()} disabled={save.isPending || !name.trim() || tournament.status === 'COMPLETED'} data-testid="save-details">Save the details</Button></Box>
        </Stack>
      </Paper>

      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <Typography variant="subtitle1" fontWeight={700} gutterBottom>Teams ({tournament.teams.length})</Typography>
        {tournament.teams.length === 0 && <Typography variant="body2" color="text.secondary">No teams yet.</Typography>}
        <Stack spacing={0.5} sx={{ mb: 1.5 }} data-testid="team-list">
          {tournament.teams.map((t) => (
            <Stack key={t.teamId} direction="row" justifyContent="space-between" alignItems="center">
              <Typography variant="body2">{t.seed}. {t.name}</Typography>
              {draft && <Button size="small" color="error" onClick={() => removeTeam.mutate(t.teamId)} disabled={removeTeam.isPending} data-testid="remove-team">Remove</Button>}
            </Stack>
          ))}
        </Stack>
        {draft ? (
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }}>
            <TextField select size="small" label="Add one of my teams" value={teamId} onChange={(e) => setTeamId(e.target.value)} sx={{ minWidth: 240 }} data-testid="team-select">
              {available.length === 0 && <MenuItem value="" disabled>No other teams of yours</MenuItem>}
              {available.map((t) => <MenuItem key={t.id} value={t.id}>{t.name}</MenuItem>)}
            </TextField>
            <Button variant="outlined" disabled={!teamId || add.isPending} onClick={() => add.mutate()} data-testid="add-team">Add the team</Button>
          </Stack>
        ) : <Typography variant="caption" color="text.secondary">Teams cannot change once the fixtures are made.</Typography>}
        {draft && (
          <>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }} sx={{ mt: 1.5 }}>
              <TextField size="small" label="Or paste the code of another person's team" value={teamCode} onChange={(e) => setTeamCode(e.target.value)} sx={{ minWidth: 320 }} slotProps={{ htmlInput: { 'data-testid': 'team-code', maxLength: 40 } }} />
              <Button variant="outlined" disabled={teamCode.trim().length < 30 || addByCode.isPending} onClick={() => addByCode.mutate()} data-testid="add-team-code">Add by code</Button>
            </Stack>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>The order the teams are added in decides the fixtures. The owner of a team finds its code at the bottom of the team's page.</Typography>
          </>
        )}
      </Paper>

      <Paper variant="outlined" sx={{ p: 2 }}>
        <Typography variant="subtitle1" fontWeight={700} gutterBottom>Fixtures</Typography>
        {draft && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
              {tournament.format === 'LEAGUE' ? 'Every team plays every other team once.' : 'The first round is made now; later rounds are made when each round has its winners.'} Once made, teams cannot be added or removed.
            </Typography>
            <Button variant="contained" disabled={tournament.teams.length < 2 || generate.isPending} onClick={() => setConfirmGenerate(true)} data-testid="generate-fixtures">Make the fixtures</Button>
            {tournament.teams.length < 2 && <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>Add at least two teams first.</Typography>}
          </>
        )}
        {tournament.status === 'ONGOING' && tournament.format === 'KNOCKOUT' && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>When every match of the round has a winner, make the next round. A tied or abandoned match needs you to decide the winner on the Fixtures tab.</Typography>
            <Button variant="contained" onClick={() => next.mutate()} disabled={next.isPending} data-testid="next-round">Make the next round</Button>
          </>
        )}
        {tournament.status === 'ONGOING' && tournament.format === 'LEAGUE' && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>{tournament.finishedCount} of {tournament.fixtureCount} matches have a result. When all of them do, finish the tournament.</Typography>
            <Button variant="contained" onClick={() => complete.mutate()} disabled={complete.isPending} data-testid="complete-tournament">Finish the tournament</Button>
          </>
        )}
        {tournament.status === 'COMPLETED' && <Typography variant="body2" color="text.secondary">This tournament is finished.</Typography>}
      </Paper>

      <Dialog open={confirmGenerate} onClose={() => setConfirmGenerate(false)}>
        <DialogTitle>Make the fixtures?</DialogTitle>
        <DialogContent>
          <DialogContentText>
            {tournament.teams.length} teams will be paired as shown in their order. Teams cannot be added or removed afterwards. A match is made for every pairing, and you can set each one up.
          </DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmGenerate(false)}>Not yet</Button>
          <Button variant="contained" disabled={generate.isPending} onClick={() => generate.mutate()} data-testid="confirm-generate">Make the fixtures</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
};

export default OrganisePanel;
