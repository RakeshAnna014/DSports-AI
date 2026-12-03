import apiClient from './client';

export type PostKind = 'PLAYER' | 'OPPONENT' | 'UMPIRE' | 'SCORER';
export type PostStatus = 'ACTIVE' | 'CLOSED' | 'HIDDEN';
export type ReportReason = 'SPAM' | 'ABUSE' | 'PERSONAL' | 'OTHER';
export type FollowType = 'TEAM' | 'PLAYER';

export interface Post {
  id: string; kind: PostKind; sport: string; city: string; playDate: string; note: string | null; authorName: string; status: PostStatus; expiresAt: string;
  responses: number; mine: boolean; responded: boolean;
}
export interface PostResponse { name: string; message: string | null; at: string }
export interface MyPost { post: Post; responses: PostResponse[] }
export interface NewPost { kind: PostKind; sport: string; city: string; playDate: string; note?: string; authorName: string }
export interface Follow { type: FollowType; targetId: string; name: string | null }
export interface FeedItem { type: 'RESULT' | 'POST'; at: string | null; text: string | null; matchId: string | null; post: Post | null }
export interface ReportLine { reason: ReportReason; detail: string | null; at: string }
export interface ReportedPost { post: Post; hiddenReason: string | null; reports: number; lines: ReportLine[] }

export const KIND_LABEL: Record<PostKind, string> = { PLAYER: 'Players', OPPONENT: 'An opponent', UMPIRE: 'An umpire', SCORER: 'A scorer' };
export const REASON_LABEL: Record<ReportReason, string> = { SPAM: 'Spam or advert', ABUSE: 'Abusive', PERSONAL: 'Shares personal details', OTHER: 'Something else' };

/** Browsing is public. There is no messaging: a response is one short note that only the author can read. */
export const communityApi = {
  browse: (params: { kind?: PostKind; city?: string; sport?: string; date?: string }) => apiClient.get<Post[]>('/v1/community/posts', { params }).then((r) => r.data),
  create: (body: NewPost) => apiClient.post<Post>('/v1/community/posts', body).then((r) => r.data),
  mine: () => apiClient.get<MyPost[]>('/v1/community/posts/mine').then((r) => r.data),
  close: (id: string) => apiClient.delete<Post>(`/v1/community/posts/${id}`).then((r) => r.data),
  respond: (id: string, body: { name: string; message?: string }) => apiClient.post<void>(`/v1/community/posts/${id}/respond`, body).then(() => undefined),
  report: (id: string, body: { reason: ReportReason; detail?: string }) => apiClient.post<void>(`/v1/community/posts/${id}/report`, body).then(() => undefined),
  follows: () => apiClient.get<Follow[]>('/v1/community/follows').then((r) => r.data),
  follow: (type: FollowType, targetId: string) => apiClient.post<void>('/v1/community/follows', { type, targetId }).then(() => undefined),
  unfollow: (type: FollowType, targetId: string) => apiClient.delete<void>(`/v1/community/follows/${type}/${targetId}`).then(() => undefined),
  feed: () => apiClient.get<FeedItem[]>('/v1/community/feed').then((r) => r.data),
  admin: {
    reports: () => apiClient.get<ReportedPost[]>('/v1/admin/community/reports').then((r) => r.data),
    hide: (id: string, reason: string) => apiClient.post<Post>(`/v1/admin/community/posts/${id}/hide`, { reason }).then((r) => r.data),
    unhide: (id: string) => apiClient.post<Post>(`/v1/admin/community/posts/${id}/unhide`).then((r) => r.data),
  },
};
