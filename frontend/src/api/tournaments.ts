import apiClient from './client';

export type TournamentFormat = 'LEAGUE' | 'KNOCKOUT';
export type TournamentStatus = 'DRAFT' | 'ONGOING' | 'COMPLETED';
export type FixtureState = 'UPCOMING' | 'LIVE' | 'FINISHED' | 'NEEDS_DECISION' | 'BYE';

export interface TeamRef { id: string; name: string }
export interface TournamentTeam { teamId: string; name: string; seed: number }
export interface Points { win: number; tie: number; noResult: number }

export interface Tournament {
  id: string; name: string; city: string | null; startsOn: string | null; endsOn: string | null; format: TournamentFormat; overs: number; ballType: string; ballsPerOver: number;
  playersPerSide: number; points: Points; status: TournamentStatus; version: number; organiser: boolean; teams: TournamentTeam[]; fixtureCount: number; finishedCount: number;
  champion: TeamRef | null; createdAt: string;
}
export interface TournamentSummary { id: string; name: string; city: string | null; startsOn: string | null; endsOn: string | null; format: TournamentFormat; overs: number; status: TournamentStatus; teamCount: number }
export interface CreateTournament {
  name: string; city?: string; startsOn?: string; endsOn?: string; format: TournamentFormat; overs: number; ballType: 'TENNIS' | 'LEATHER'; points?: Points;
}

export interface Fixture {
  id: string; round: number; position: number; teamA: TeamRef; teamB: TeamRef | null; state: FixtureState; matchId: string | null; summary: string | null; winner: TeamRef | null;
  scheduledAt: string | null; decidedReason: string | null;
}
export interface TableRow { position: number; team: TeamRef; played: number; won: number; lost: number; tied: number; noResult: number; points: number; netRunRate: number }
export interface Standings { rows: TableRow[]; points: Points; note: string }
export interface BoardEntry { rank: number; playerId: string; name: string; value: number; runs: number; balls: number; wickets: number; ballsBowled: number; runsConceded: number; sixes: number }
export interface Leaderboards { mostRuns: BoardEntry[]; mostWickets: BoardEntry[]; mostSixes: BoardEntry[]; bestStrikeRate: BoardEntry[]; bestEconomy: BoardEntry[]; minBallsFaced: number; minBallsBowled: number }
export interface Award { playerId: string; name: string; points: number; breakdown: Record<string, number> }
export interface MatchAward { fixtureId: string; matchId: string; round: number; teamA: TeamRef; teamB: TeamRef; playerOfTheMatch: Award }
export interface Awards { playerOfTheTournament: Award | null; playersOfTheMatch: MatchAward[]; weights: Record<string, number> }

export type InviteStatus = 'ACTIVE' | 'USED' | 'REVOKED' | 'EXPIRED';
export interface ScorerInvite { id: string; status: InviteStatus; createdAt: string; expiresAt: string; usedAt: string | null }
export interface CreatedInvite { id: string; matchId: string; token: string; expiresAt: string }
export interface RedeemedInvite { matchId: string; teamA: string; teamB: string }

const t = (id: string) => `/v1/tournaments/${id}`;

/** Reading is public; creating and changing need a sign-in and the server lets only the organiser change a tournament. */
export const tournamentsApi = {
  list: (params: { city?: string; status?: TournamentStatus; page?: number; size?: number }) => apiClient.get<TournamentSummary[]>('/v1/tournaments', { params }).then((r) => r.data),
  mine: () => apiClient.get<TournamentSummary[]>('/v1/tournaments/mine').then((r) => r.data),
  get: (id: string) => apiClient.get<Tournament>(t(id)).then((r) => r.data),
  create: (body: CreateTournament) => apiClient.post<Tournament>('/v1/tournaments', body).then((r) => r.data),
  update: (id: string, body: { name: string; city?: string; startsOn?: string; endsOn?: string; expectedVersion: number }) => apiClient.put<Tournament>(t(id), body).then((r) => r.data),
  addTeam: (id: string, teamId: string) => apiClient.post<Tournament>(`${t(id)}/teams`, { teamId }).then((r) => r.data),
  removeTeam: (id: string, teamId: string) => apiClient.delete<Tournament>(`${t(id)}/teams/${teamId}`).then((r) => r.data),
  generate: (id: string) => apiClient.post<Tournament>(`${t(id)}/fixtures`).then((r) => r.data),
  nextRound: (id: string) => apiClient.post<Tournament>(`${t(id)}/rounds/next`).then((r) => r.data),
  complete: (id: string) => apiClient.post<Tournament>(`${t(id)}/complete`).then((r) => r.data),
  decide: (id: string, fixtureId: string, winnerTeamId: string, reason: string) => apiClient.post<Fixture>(`${t(id)}/fixtures/${fixtureId}/decision`, { winnerTeamId, reason }).then((r) => r.data),
  fixtures: (id: string) => apiClient.get<Fixture[]>(`${t(id)}/fixtures`).then((r) => r.data),
  table: (id: string) => apiClient.get<Standings>(`${t(id)}/table`).then((r) => r.data),
  leaderboards: (id: string) => apiClient.get<Leaderboards>(`${t(id)}/leaderboards`).then((r) => r.data),
  awards: (id: string) => apiClient.get<Awards>(`${t(id)}/awards`).then((r) => r.data),
};

export const scorerInvitesApi = {
  create: (matchId: string) => apiClient.post<CreatedInvite>(`/v1/matches/${matchId}/scorer-invites`).then((r) => r.data),
  list: (matchId: string) => apiClient.get<ScorerInvite[]>(`/v1/matches/${matchId}/scorer-invites`).then((r) => r.data),
  revoke: (matchId: string, inviteId: string) => apiClient.delete<ScorerInvite>(`/v1/matches/${matchId}/scorer-invites/${inviteId}`).then((r) => r.data),
  redeem: (token: string) => apiClient.post<RedeemedInvite>('/v1/scorer-invites/redeem', { token }).then((r) => r.data),
};

/** The address to share. The secret is in the fragment (after #), which a browser never sends to a server, so it stays out of access logs and referrer headers. */
export const inviteLink = (token: string, origin = window.location.origin) => `${origin}/scorer-invite#${token}`;

export const tokenFromHash = (hash: string) => {
  const token = hash.replace(/^#/, '').trim();
  return /^[A-Za-z0-9_-]{20,100}$/.test(token) ? token : null;
};
