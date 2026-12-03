import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Paper, Skeleton, Stack, Tab, Table, TableBody, TableCell, TableContainer, TableHead,
  TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import { EmojiEvents } from '@mui/icons-material';
import { Link as RouterLink, useParams } from 'react-router-dom';
import { tournamentsApi, type BoardEntry, type Fixture, type Tournament } from '@/api/tournaments';
import { EmptyState, ErrorState } from '@/components/common/States';
import { communityApi } from '@/api/community';
import { useAuthStore } from '@/store/authStore';
import OrganisePanel from './OrganisePanel';
import ScorerInviteDialog from './ScorerInviteDialog';
import { FORMAT_LABEL, STATUS_LABEL, formatNrr, tournamentError } from './tournamentError';

const dateText = (d: string | null) => (d ? new Date(`${d}T00:00:00`).toLocaleDateString('en-GB', { dateStyle: 'medium' }) : null);
const STATE_LABEL: Record<Fixture['state'], string> = { UPCOMING: 'To play', LIVE: 'Live', FINISHED: 'Finished', NEEDS_DECISION: 'Needs your decision', BYE: 'Bye' };

/** Follow or unfollow a team (signed in only). Followed teams' finished matches appear in the community feed. */
const FollowTeam = ({ teamId, name, followed }: { teamId: string; name: string; followed: boolean }) => {
  const qc = useQueryClient();
  const toggle = useMutation({
    mutationFn: () => (followed ? communityApi.unfollow('TEAM', teamId) : communityApi.follow('TEAM', teamId)),
    onSuccess: () => void qc.invalidateQueries({ queryKey: ['community'] }),
  });
  return (
    <Button size="small" sx={{ ml: 1 }} variant={followed ? 'contained' : 'outlined'} disabled={toggle.isPending} onClick={() => toggle.mutate()} aria-label={`${followed ? 'Unfollow' : 'Follow'} ${name}`} data-testid="follow-team">
      {followed ? 'Following' : 'Follow'}
    </Button>
  );
};

const StandingsTab = ({ id }: { id: string }) => {
  const { isAuthenticated } = useAuthStore();
  const follows = useQuery({ queryKey: ['community', 'follows'], queryFn: communityApi.follows, enabled: isAuthenticated });
  const followedIds = new Set((follows.data ?? []).filter((f) => f.type === 'TEAM').map((f) => f.targetId));
  const table = useQuery({ queryKey: ['tournament-table', id], queryFn: () => tournamentsApi.table(id), refetchInterval: 20000 });
  if (table.isError) return <ErrorState body="We couldn't load the table." onRetry={() => void table.refetch()} />;
  if (!table.data) return <Skeleton variant="rounded" height={140} />;
  if (table.data.rows.length === 0) return <EmptyState title="No teams yet" body="The table appears when teams join." />;
  return (
    <Box data-testid="standings">
      <TableContainer component={Paper} variant="outlined">
        <Table size="small" aria-label="Points table">
          <TableHead>
            <TableRow>
              <TableCell>#</TableCell><TableCell>Team</TableCell><TableCell align="right">P</TableCell><TableCell align="right">W</TableCell><TableCell align="right">L</TableCell>
              <TableCell align="right">T</TableCell><TableCell align="right">NR</TableCell><TableCell align="right">Pts</TableCell><TableCell align="right">NRR</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {table.data.rows.map((r) => (
              <TableRow key={r.team.id} data-testid="standing-row">
                <TableCell>{r.position}</TableCell><TableCell sx={{ fontWeight: 700 }}>{r.team.name}{isAuthenticated && <FollowTeam teamId={r.team.id} name={r.team.name} followed={followedIds.has(r.team.id)} />}</TableCell><TableCell align="right">{r.played}</TableCell><TableCell align="right">{r.won}</TableCell>
                <TableCell align="right">{r.lost}</TableCell><TableCell align="right">{r.tied}</TableCell><TableCell align="right">{r.noResult}</TableCell>
                <TableCell align="right" sx={{ fontWeight: 700 }}>{r.points}</TableCell><TableCell align="right">{formatNrr(r.netRunRate)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>{table.data.note} P played, W won, L lost, T tied, NR no result, NRR net run rate.</Typography>
    </Box>
  );
};

const FixturesTab = ({ tournament }: { tournament: Tournament }) => {
  const queryClient = useQueryClient();
  const fixtures = useQuery({ queryKey: ['tournament-fixtures', tournament.id], queryFn: () => tournamentsApi.fixtures(tournament.id), refetchInterval: 20000 });
  const [inviteFor, setInviteFor] = useState<Fixture | null>(null);
  const [deciding, setDeciding] = useState<Fixture | null>(null);
  const [winner, setWinner] = useState('');
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | null>(null);

  const decide = useMutation({
    mutationFn: () => tournamentsApi.decide(tournament.id, (deciding as Fixture).id, winner, reason.trim()),
    onSuccess: () => { setDeciding(null); setWinner(''); setReason(''); setError(null); for (const k of ['tournament-fixtures', 'tournament']) void queryClient.invalidateQueries({ queryKey: [k] }); },
    onError: (err) => setError(tournamentError(err, 'The decision could not be saved.')),
  });

  if (fixtures.isError) return <ErrorState body="We couldn't load the fixtures." onRetry={() => void fixtures.refetch()} />;
  if (!fixtures.data) return <Skeleton variant="rounded" height={140} />;
  if (fixtures.data.length === 0) {
    return <EmptyState title="No fixtures yet" body={tournament.organiser ? 'Add the teams, then make the fixtures on the Organise tab.' : 'The organiser has not made the fixtures yet.'} />;
  }
  const rounds = [...new Set(fixtures.data.map((f) => f.round))].sort((a, b) => a - b);
  const lastRound = rounds[rounds.length - 1];
  const roundName = (round: number) => (tournament.format === 'KNOCKOUT' ? (round === lastRound && tournament.status === 'COMPLETED' ? 'Final' : `Round ${round}`) : `Round ${round}`);

  return (
    <Box data-testid="fixtures">
      {rounds.map((round) => (
        <Box key={round} sx={{ mb: 2 }}>
          <Typography variant="subtitle1" fontWeight={700} gutterBottom>{roundName(round)}</Typography>
          <Stack spacing={1}>
            {fixtures.data.filter((f) => f.round === round).map((f) => (
              <Card key={f.id} variant="outlined" data-testid="fixture" data-state={f.state}>
                <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
                  <Stack direction="row" justifyContent="space-between" alignItems="center" spacing={1} flexWrap="wrap" useFlexGap>
                    <Typography variant="body1" fontWeight={700}>{f.teamA.name}{f.teamB ? ` vs ${f.teamB.name}` : ''}</Typography>
                    <Chip size="small" label={STATE_LABEL[f.state]} color={f.state === 'LIVE' ? 'error' : f.state === 'NEEDS_DECISION' ? 'warning' : f.state === 'FINISHED' ? 'success' : 'default'} />
                  </Stack>
                  {f.summary && <Typography variant="body2" color="text.secondary" data-testid="fixture-summary">{f.summary}</Typography>}
                  {f.scheduledAt && <Typography variant="caption" color="text.secondary">{new Date(f.scheduledAt).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' })}</Typography>}
                  <Stack direction="row" spacing={1} sx={{ mt: 1 }} flexWrap="wrap" useFlexGap>
                    {f.matchId && (f.state === 'LIVE' || f.state === 'FINISHED' || f.state === 'NEEDS_DECISION') && <Button size="small" component={RouterLink} to={`/m/${f.matchId}`} data-testid="fixture-scorecard">Scorecard</Button>}
                    {tournament.organiser && f.matchId && f.state !== 'FINISHED' && (
                      <>
                        <Button size="small" component={RouterLink} to={`/matches/${f.matchId}/setup`} data-testid="fixture-setup">Set up the match</Button>
                        <Button size="small" onClick={() => setInviteFor(f)} data-testid="fixture-invite">Invite a scorer</Button>
                      </>
                    )}
                    {tournament.organiser && f.state === 'NEEDS_DECISION' && <Button size="small" color="warning" onClick={() => { setDeciding(f); setError(null); }} data-testid="fixture-decide">Decide the winner</Button>}
                  </Stack>
                </CardContent>
              </Card>
            ))}
          </Stack>
        </Box>
      ))}

      <ScorerInviteDialog matchId={inviteFor?.matchId ?? null} title={inviteFor ? `${inviteFor.teamA.name} vs ${inviteFor.teamB?.name ?? ''}` : ''} onClose={() => setInviteFor(null)} />

      <Dialog open={!!deciding} onClose={() => setDeciding(null)} fullWidth maxWidth="xs">
        <DialogTitle>Decide the winner</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>This match has no winner (it was tied, abandoned or had no result). Choose the team that goes through and say why. It is recorded with your name and the time, and it can be made only once.</Typography>
          <Stack spacing={1.5}>
            <TextField select size="small" label="Team that goes through" value={winner} onChange={(e) => setWinner(e.target.value)} data-testid="decide-winner">
              {deciding && [deciding.teamA, deciding.teamB].filter((t): t is NonNullable<typeof t> => !!t).map((t) => <MenuItem key={t.id} value={t.id}>{t.name}</MenuItem>)}
            </TextField>
            <TextField size="small" label="Why" value={reason} onChange={(e) => setReason(e.target.value)} helperText="For example: decided by a coin toss" slotProps={{ htmlInput: { maxLength: 200, 'data-testid': 'decide-reason' } }} />
            {error && <Alert severity="error" data-testid="decide-error">{error}</Alert>}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setDeciding(null)}>Cancel</Button>
          <Button variant="contained" disabled={!winner || reason.trim().length < 3 || decide.isPending} onClick={() => decide.mutate()} data-testid="decide-save">Save the decision</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
};

const Board = ({ title, rows, value, testId }: { title: string; rows: BoardEntry[]; value: (e: BoardEntry) => string; testId: string }) => (
  <Paper variant="outlined" sx={{ p: 1.5 }} data-testid={testId}>
    <Typography variant="subtitle2" fontWeight={700} gutterBottom>{title}</Typography>
    {rows.length === 0 ? <Typography variant="body2" color="text.secondary">Nobody yet.</Typography> : (
      <Stack spacing={0.25}>
        {rows.map((e) => (
          <Stack key={e.playerId} direction="row" justifyContent="space-between" data-testid="board-row">
            <Typography variant="body2">{e.rank}. <Typography component={RouterLink} to={`/p/${e.playerId}`} variant="body2" sx={{ color: 'inherit' }}>{e.name}</Typography></Typography>
            <Typography variant="body2" fontWeight={700}>{value(e)}</Typography>
          </Stack>
        ))}
      </Stack>
    )}
  </Paper>
);

const LeadersTab = ({ id }: { id: string }) => {
  const boards = useQuery({ queryKey: ['tournament-leaders', id], queryFn: () => tournamentsApi.leaderboards(id) });
  if (boards.isError) return <ErrorState body="We couldn't load the leaders." onRetry={() => void boards.refetch()} />;
  if (!boards.data) return <Skeleton variant="rounded" height={140} />;
  const b = boards.data;
  return (
    <Box data-testid="leaders">
      <Box sx={{ display: 'grid', gap: 1.5, gridTemplateColumns: { xs: '1fr', md: '1fr 1fr' } }}>
        <Board testId="board-runs" title="Most runs" rows={b.mostRuns} value={(e) => `${e.runs}`} />
        <Board testId="board-wickets" title="Most wickets" rows={b.mostWickets} value={(e) => `${e.wickets}`} />
        <Board testId="board-sixes" title="Most sixes" rows={b.mostSixes} value={(e) => `${e.sixes}`} />
        <Board testId="board-sr" title={`Best strike rate (at least ${b.minBallsFaced} balls faced)`} rows={b.bestStrikeRate} value={(e) => Number(e.value).toFixed(2)} />
        <Board testId="board-economy" title={`Best economy (at least ${b.minBallsBowled} balls bowled)`} rows={b.bestEconomy} value={(e) => Number(e.value).toFixed(2)} />
      </Box>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>Worked out from the scored matches of this tournament. Strike rate is runs per 100 balls; economy is runs conceded per over.</Typography>
    </Box>
  );
};

const AwardsTab = ({ id }: { id: string }) => {
  const awards = useQuery({ queryKey: ['tournament-awards', id], queryFn: () => tournamentsApi.awards(id) });
  if (awards.isError) return <ErrorState body="We couldn't load the awards." onRetry={() => void awards.refetch()} />;
  if (!awards.data) return <Skeleton variant="rounded" height={140} />;
  const { playerOfTheTournament: best, playersOfTheMatch: perMatch, weights } = awards.data;
  const reason = (breakdown: Record<string, number>) => Object.entries(breakdown).map(([k, v]) => `${k} ${v}`).join(' · ');
  if (!best) return <EmptyState icon={<EmojiEvents sx={{ fontSize: 56 }} />} title="No awards yet" body="Awards appear after the first match is finished." />;
  return (
    <Box data-testid="awards">
      <Paper variant="outlined" sx={{ p: 2, mb: 2 }} data-testid="award-tournament">
        <Typography variant="overline" color="text.secondary">Player of the tournament</Typography>
        <Typography variant="h6" component={RouterLink} to={`/p/${best.playerId}`} sx={{ display: 'block', color: 'inherit' }}>{best.name}</Typography>
        <Typography variant="body2" color="text.secondary">{best.points} points: {reason(best.breakdown)}</Typography>
      </Paper>
      <Typography variant="subtitle1" fontWeight={700} gutterBottom>Player of the match</Typography>
      <Stack spacing={1} sx={{ mb: 2 }}>
        {perMatch.map((m) => (
          <Paper key={m.fixtureId} variant="outlined" sx={{ p: 1.5 }} data-testid="award-match">
            <Typography variant="body2" color="text.secondary">Round {m.round}: {m.teamA.name} vs {m.teamB.name}</Typography>
            <Typography variant="body1" fontWeight={700}>{m.playerOfTheMatch.name} <Typography component="span" variant="body2" color="text.secondary">· {m.playerOfTheMatch.points} points ({reason(m.playerOfTheMatch.breakdown)})</Typography></Typography>
          </Paper>
        ))}
      </Stack>
      <Typography variant="caption" color="text.secondary" data-testid="award-weights">
        How points are given: {Object.entries(weights).map(([k, v]) => `${k} ${v}`).join(', ')}. The player with the most points wins; if they are level, the one with more runs, then more wickets.
      </Typography>
    </Box>
  );
};

/** One tournament, for anyone: the table, fixtures, leaders and awards. The organiser also sees an Organise tab. Everything is read live from the scored matches. */
const TournamentPage = () => {
  const { id = '' } = useParams<{ id: string }>();
  const tournament = useQuery({ queryKey: ['tournament', id], queryFn: () => tournamentsApi.get(id), enabled: !!id });
  const [tab, setTab] = useState<string | null>(null);

  if (tournament.isError) return <ErrorState title="Tournament not found" body="We couldn't find that tournament." onRetry={() => void tournament.refetch()} />;
  const t = tournament.data;
  if (!t) return <Skeleton variant="rounded" height={200} />;

  const tabs = [
    ...(t.format === 'LEAGUE' ? [{ key: 'table', label: 'Table' }] : []),
    { key: 'fixtures', label: 'Fixtures' },
    ...(t.format === 'KNOCKOUT' ? [{ key: 'table', label: 'Table' }] : []),
    { key: 'leaders', label: 'Leaders' },
    { key: 'awards', label: 'Awards' },
    ...(t.organiser ? [{ key: 'organise', label: 'Organise' }] : []),
  ];
  const active = tab && tabs.some((x) => x.key === tab) ? tab : t.status === 'DRAFT' && t.organiser ? 'organise' : tabs[0].key;

  return (
    <Box sx={{ maxWidth: 860, mx: 'auto' }} data-testid="tournament-page">
      <Button size="small" component={RouterLink} to="/tournaments" sx={{ mb: 1 }}>← All tournaments</Button>
      <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
        <Typography variant="h4" component="h1">{t.name}</Typography>
        <Chip label={STATUS_LABEL[t.status]} color={t.status === 'ONGOING' ? 'primary' : t.status === 'COMPLETED' ? 'success' : 'default'} data-testid="tournament-status" />
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
        {[FORMAT_LABEL[t.format], `${t.overs} overs`, t.ballType === 'LEATHER' ? 'leather ball' : 'tennis ball', t.city, [dateText(t.startsOn), dateText(t.endsOn)].filter(Boolean).join(' to '), `${t.teams.length} teams`].filter(Boolean).join(' · ')}
      </Typography>
      {t.champion && (
        <Alert icon={<EmojiEvents />} severity="success" sx={{ mb: 2 }} data-testid="champion">Champions: <b>{t.champion.name}</b></Alert>
      )}
      {t.status === 'DRAFT' && !t.organiser && <Alert severity="info" sx={{ mb: 2 }}>The organiser is still setting this tournament up.</Alert>}

      <Tabs value={active} onChange={(_, v: string) => setTab(v)} variant="scrollable" scrollButtons="auto" sx={{ mb: 2 }} aria-label="Tournament sections">
        {tabs.map((x) => <Tab key={x.key} value={x.key} label={x.label} data-testid={`tab-${x.key}`} />)}
      </Tabs>

      {active === 'table' && <StandingsTab id={t.id} />}
      {active === 'fixtures' && <FixturesTab tournament={t} />}
      {active === 'leaders' && <LeadersTab id={t.id} />}
      {active === 'awards' && <AwardsTab id={t.id} />}
      {active === 'organise' && t.organiser && <OrganisePanel tournament={t} />}
    </Box>
  );
};

export default TournamentPage;
