import { getToken, type AuthUser } from "../auth";
import { keyForMutation, mutationScope, settleMutation } from "./idempotency";
import type {
  AdminStats,
  AlternativePlan,
  AssistantAnswer,
  ChangeLog,
  ChatMessage,
  Conversation,
  DashboardData,
  DiscussionPost,
  ExternalEvent,
  GroupMember,
  GuideComment,
  ImpactAssessment,
  ItineraryNode,
  MemberConstraint,
  NodeChange,
  NodeNote,
  NodeVoteChoice,
  NodeVoteTally,
  NotificationItem,
  PlanCandidate,
  PlanVote,
  TravelGuide,
  TravelGroup,
  Trip,
  TripExpenseItem,
  TripSettlement,
} from "../types";

export type VoteChoice = "APPROVE" | "REJECT" | "ABSTAIN";

export type GuidePublishDraft = {
  tripId: number;
  note: string;
  city?: string;
  theme?: string;
  cover?: string;
  tags?: string[];
};

export const apiBase = import.meta.env.VITE_API_BASE ?? "";

export class ApiError extends Error {
  readonly status?: number;
  readonly endpoint: string;
  readonly isNetworkError: boolean;

  constructor(message: string, options: { status?: number; endpoint: string; isNetworkError?: boolean }) {
    super(message);
    this.name = "ApiError";
    this.status = options.status;
    this.endpoint = options.endpoint;
    this.isNetworkError = options.isNetworkError ?? false;
  }
}

export type AuthResponse = {
  token: string;
  userId: number;
  name: string;
  email: string;
  phone?: string;
  admin?: boolean;
};

export type FriendshipRequest = {
  id: number;
  requester: AuthUser;
  addressee: AuthUser;
  status: "PENDING" | "ACCEPTED" | "REJECTED";
};

export type TripRisk = {
  tripId: number;
  overallScore: number;
  riskLevel: string;
  totalNodes: number;
  affectedNodes: number;
  assessments: ImpactAssessment[];
};

export type WeatherPreview = {
  available: boolean;
  placeName?: string;
  tempMin?: number;
  tempMax?: number;
  phrase?: string;
  hasAlert: boolean;
  hasPrecipitation: boolean;
  wind?: string;
  precipitation?: string;
  source?: "live" | "offline";
  message?: string;
};

export type AiPlace = {
  placeName: string;
  category: "吃" | "喝" | "玩" | "乐" | "住";
  nodeType: ItineraryNode["nodeType"];
  description: string;
  latitude: number;
  longitude: number;
  suggestedDurationMinutes: number;
};

export type AiPlanResult = {
  available: boolean;
  source: "ai" | "offline";
  city: string;
  places: AiPlace[];
  message?: string;
};

export type MapPlace = {
  name?: string;
  lat?: number;
  lng?: number;
  address?: string;
  province?: string;
  city?: string;
  area?: string;
  uid?: string;
  telephone?: string;
  overallRating?: number;
  commentNum?: number;
  price?: number;
  tag?: string;
  image?: string;
  distanceMeters?: number;
};

export type MapPlaceDetail = {
  uid?: string;
  name?: string;
  lat?: number;
  lng?: number;
  address?: string;
  telephone?: string;
  overallRating?: number;
  commentNum?: number;
  price?: number;
  tag?: string;
  image?: string;
};

export type MapRoute = {
  available: boolean;
  mode: "driving" | "riding" | "walking";
  distanceMeters?: number;
  durationSeconds?: number;
  message?: string;
};

export type MapConfig = {
  available: boolean;
  ak: string;
};

export type MapSearchResult = {
  available: boolean;
  places: MapPlace[];
  message?: string;
};

export type MapPlaceResult = {
  available: boolean;
  place?: MapPlaceDetail;
  message?: string;
};

export type MapGeocode = {
  available: boolean;
  lat?: number;
  lng?: number;
  message?: string;
};

export type MapResolve = {
  available: boolean;
  lat?: number;
  lng?: number;
  uid?: string;
  name?: string;
};

export type HotelRecommendation = {
  uid?: string;
  name: string;
  lat?: number;
  lng?: number;
  address?: string;
  price?: number;
  rating?: number;
  tag?: string;
  image?: string;
  distanceMeters?: number;
  transitConvenient: boolean;
  transitNote?: string;
  foodNearby: boolean;
  foodNote?: string;
  category: string;
};

export type HotelCategory = {
  key: "value" | "business" | "luxury" | "scenic" | string;
  label: string;
  hotels: HotelRecommendation[];
};

export type HotelRecommendations = {
  available: boolean;
  categories: HotelCategory[];
  message?: string;
};

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const endpoint = `${apiBase}${path}`;
  const token = getToken();
  const headers = new Headers(init?.headers);
  headers.set("Content-Type", "application/json");
  if (token) headers.set("Authorization", `Bearer ${token}`);
  const method = (init?.method ?? "GET").toUpperCase();
  const mutating = method !== "GET" && method !== "HEAD";
  const scope = mutating ? mutationScope(method, path, init?.body ?? null) : "";
  if (mutating && !headers.has("Idempotency-Key")) {
    headers.set("Idempotency-Key", keyForMutation(scope));
  }
  let response: Response;
  try {
    response = await fetch(endpoint, { ...init, headers });
  } catch {
    if (mutating) settleMutation(scope, "retryable");
    throw new ApiError(`无法连接后端服务：${apiBase}`, { endpoint, isNetworkError: true });
  }
  if (!response.ok) {
    let message = `后端请求失败（${response.status}）`;
    try {
      const body = (await response.json()) as { message?: string };
      if (body.message) message = body.message;
    } catch {
      // Keep the HTTP status message when the response is not JSON.
    }
    if (mutating) {
      const retryable = response.status >= 500 || response.status === 409;
      settleMutation(scope, retryable ? "retryable" : "failed");
    }
    throw new ApiError(message, { endpoint, status: response.status });
  }
  if (mutating) settleMutation(scope, "success");
  if (response.status === 204) return undefined as T;
  try {
    return (await response.json()) as T;
  } catch {
    throw new ApiError("后端返回了无法解析的数据", { endpoint, status: response.status });
  }
}

export const api = {
  async login(email: string, password: string): Promise<AuthResponse> {
    return request<AuthResponse>("/api/auth/login", {
      method: "POST",
      body: JSON.stringify({ email, password }),
    });
  },
  async register(name: string, email: string, password: string, phone?: string): Promise<AuthResponse> {
    return request<AuthResponse>("/api/auth/register", {
      method: "POST",
      body: JSON.stringify({ name, email, password, phone }),
    });
  },
  async me(): Promise<AuthUser> {
    return request<AuthUser>("/api/auth/me");
  },
  async updateProfile(profile: Pick<AuthUser, "name" | "email" | "phone">): Promise<AuthUser> {
    return request<AuthUser>("/api/auth/me", {
      method: "PATCH",
      body: JSON.stringify(profile),
    });
  },
  async changePassword(currentPassword: string, newPassword: string): Promise<void> {
    return request<void>("/api/auth/me/password", {
      method: "POST",
      body: JSON.stringify({ currentPassword, newPassword }),
    });
  },
  async deleteAccount(): Promise<void> {
    return request<void>("/api/auth/me", { method: "DELETE" });
  },
  async searchFriends(keyword: string): Promise<AuthUser[]> {
    return request<AuthUser[]>(`/api/friends/search?keyword=${encodeURIComponent(keyword)}`);
  },
  async friends(): Promise<AuthUser[]> {
    return request<AuthUser[]>("/api/friends");
  },
  async incomingFriendRequests(): Promise<FriendshipRequest[]> {
    return request<FriendshipRequest[]>("/api/friends/requests/incoming");
  },
  async outgoingFriendRequests(): Promise<FriendshipRequest[]> {
    return request<FriendshipRequest[]>("/api/friends/requests/outgoing");
  },
  async sendFriendRequest(addresseeId: number): Promise<FriendshipRequest> {
    return request<FriendshipRequest>("/api/friends/request", {
      method: "POST",
      body: JSON.stringify({ addresseeId }),
    });
  },
  async acceptFriendRequest(id: number): Promise<FriendshipRequest> {
    return request<FriendshipRequest>(`/api/friends/requests/${id}/accept`, { method: "POST" });
  },
  async rejectFriendRequest(id: number): Promise<FriendshipRequest> {
    return request<FriendshipRequest>(`/api/friends/requests/${id}/reject`, { method: "POST" });
  },
  async deleteFriend(friendId: number): Promise<void> {
    return request<void>(`/api/friends/${friendId}`, { method: "DELETE" });
  },
  async dashboard(): Promise<DashboardData> {
    const [trips, user, events, inbox] = await Promise.all([
      request<Trip[]>("/api/trips"),
      api.me(),
      request<ExternalEvent[]>("/api/events/active"),
      api.notifications().catch(() => [] as NotificationItem[]),
    ]);
    const activeTrip = trips.find((trip) => trip.status === "ONGOING") ?? trips[0];
    const tones: Record<string, "coral" | "mint" | "sky"> = { "new-plans": "sky", "plan-accepted": "mint", "plan-rejected": "coral" };
    const notifications = inbox.slice(0, 5).map((item) => ({
      id: item.id,
      title: item.title,
      detail: item.detail,
      time: item.createdAt,
      tone: tones[item.type] ?? "sky",
    }));
    return { user, trips, activeTrip, events, notifications };
  },
  async trips(): Promise<Trip[]> {
    return request<Trip[]>("/api/trips");
  },
  async guides(): Promise<TravelGuide[]> {
    return request<TravelGuide[]>("/api/guides");
  },
  async guide(id: number): Promise<TravelGuide> {
    return request<TravelGuide>(`/api/guides/${id}`);
  },
  async guidesByAuthor(authorId: number): Promise<TravelGuide[]> {
    return request<TravelGuide[]>(`/api/guides/author/${authorId}`);
  },
  async guideComments(guideId: number): Promise<GuideComment[]> {
    return request<GuideComment[]>(`/api/guides/${guideId}/comments`);
  },
  async addGuideComment(guideId: number, body: string): Promise<GuideComment> {
    return request<GuideComment>(`/api/guides/${guideId}/comments`, {
      method: "POST",
      body: JSON.stringify({ body }),
    });
  },
  async toggleGuideSave(id: number): Promise<TravelGuide> {
    return request<TravelGuide>(`/api/guides/${id}/save`, { method: "POST" });
  },
  /** 本地图片上传，返回可直接放进 <img src> 的地址。 */
  async uploadImage(file: File): Promise<string> {
    const form = new FormData();
    form.append("file", file);
    const token = getToken();
    const headers = new Headers();
    if (token) headers.set("Authorization", `Bearer ${token}`);
    const endpoint = `${apiBase}/api/uploads/images`;
    let response: Response;
    try {
      response = await fetch(endpoint, { method: "POST", headers, body: form });
    } catch {
      throw new ApiError(`无法连接后端服务：${apiBase}`, { endpoint, isNetworkError: true });
    }
    if (!response.ok) {
      let message = `图片上传失败（${response.status}）`;
      try {
        const body = (await response.json()) as { message?: string };
        if (body.message) message = body.message;
      } catch {
        // Keep the HTTP status message when the response is not JSON.
      }
      throw new ApiError(message, { endpoint, status: response.status });
    }
    const body = (await response.json()) as { url: string };
    return body.url;
  },
  async publishGuide(draft: GuidePublishDraft): Promise<TravelGuide> {
    return request<TravelGuide>("/api/guides", {
      method: "POST",
      body: JSON.stringify(draft),
    });
  },
  async discussions(tripId: number): Promise<DiscussionPost[]> {
    return request<DiscussionPost[]>(`/api/trips/${tripId}/discussions`);
  },
  async postDiscussion(tripId: number, body: string): Promise<DiscussionPost> {
    return request<DiscussionPost>(`/api/trips/${tripId}/discussions`, {
      method: "POST",
      body: JSON.stringify({ body }),
    });
  },
  async likeDiscussion(postId: number): Promise<DiscussionPost> {
    return request<DiscussionPost>(`/api/discussions/${postId}/like`, {
      method: "POST",
    });
  },
  async notifications(): Promise<NotificationItem[]> {
    return request<NotificationItem[]>("/api/notifications");
  },
  async markNotificationRead(id: number): Promise<NotificationItem> {
    return request<NotificationItem>(`/api/notifications/${id}/read`, {
      method: "POST",
    });
  },
  async markAllNotificationsRead(): Promise<void> {
    await request<void>("/api/notifications/read-all", { method: "POST" });
  },
  async deleteNotification(id: number): Promise<void> {
    await request<void>(`/api/notifications/${id}`, { method: "DELETE" });
  },
  async clearNotifications(onlyRead = false): Promise<void> {
    await request<void>(`/api/notifications?onlyRead=${onlyRead}`, { method: "DELETE" });
  },
  async expenses(tripId: number): Promise<TripExpenseItem[]> {
    return request<TripExpenseItem[]>(`/api/trips/${tripId}/expenses`);
  },
  async addExpense(tripId: number, expense: { label: string; category: string; amount: number }): Promise<TripExpenseItem> {
    return request<TripExpenseItem>(`/api/trips/${tripId}/expenses`, {
      method: "POST",
      body: JSON.stringify(expense),
    });
  },
  async settlement(tripId: number): Promise<TripSettlement> {
    return request<TripSettlement>(`/api/trips/${tripId}/settlement`);
  },
  async adminStats(): Promise<AdminStats> {
    return request<AdminStats>("/api/admin/stats");
  },
  async trip(id: number): Promise<Trip> {
    return request<Trip>(`/api/trips/${id}`);
  },
  async createTrip(groupId: number, trip: Pick<Trip, "title" | "status" | "startDate" | "endDate" | "totalBudget">): Promise<Trip> {
    return request<Trip>(`/api/trips?groupId=${groupId}`, {
      method: "POST",
      body: JSON.stringify(trip),
    });
  },
  async addNode(tripId: number, node: Omit<ItineraryNode, "id">): Promise<ItineraryNode> {
    return request<ItineraryNode>(`/api/trips/${tripId}/nodes`, {
      method: "POST",
      body: JSON.stringify(node),
    });
  },
  async updateNode(tripId: number, nodeId: number, node: Partial<Omit<ItineraryNode, "id" | "status">>): Promise<ItineraryNode> {
    return request<ItineraryNode>(`/api/trips/${tripId}/nodes/${nodeId}`, {
      method: "PUT",
      body: JSON.stringify(node),
    });
  },
  async deleteNode(tripId: number, nodeId: number): Promise<void> {
    await request<void>(`/api/trips/${tripId}/nodes/${nodeId}`, { method: "DELETE" });
  },
  async nodeNotes(tripId: number, nodeId: number): Promise<NodeNote[]> {
    return request<NodeNote[]>(`/api/trips/${tripId}/nodes/${nodeId}/notes`);
  },
  async addNodeNote(tripId: number, nodeId: number, content: string): Promise<NodeNote> {
    return request<NodeNote>(`/api/trips/${tripId}/nodes/${nodeId}/notes`, {
      method: "POST",
      body: JSON.stringify({ content }),
    });
  },
  async previewWeather(lat: number, lon: number): Promise<WeatherPreview> {
    return request<WeatherPreview>(`/api/weather/preview?lat=${encodeURIComponent(lat)}&lon=${encodeURIComponent(lon)}`);
  },
  async aiPlan(city: string, days: number, interests?: string, groupId?: number): Promise<AiPlanResult> {
    const params = new URLSearchParams({ city, days: String(days) });
    if (interests?.trim()) params.set("interests", interests.trim());
    if (groupId !== undefined) params.set("groupId", String(groupId));
    return request<AiPlanResult>(`/api/ai/plan?${params.toString()}`);
  },
  async mapConfig(): Promise<MapConfig> {
    return request<MapConfig>("/api/map/config");
  },
  async mapSearch(query: string, region: string): Promise<MapSearchResult> {
    const params = new URLSearchParams({ query, region });
    return request<MapSearchResult>(`/api/map/search?${params.toString()}`);
  },
  async mapNearby(
    query: string,
    lat: number,
    lng: number,
    radius = 3000,
  ): Promise<MapSearchResult> {
    const params = new URLSearchParams({
      query,
      lat: String(lat),
      lng: String(lng),
      radius: String(radius),
    });
    return request<MapSearchResult>(`/api/map/nearby?${params.toString()}`);
  },
  async mapResolve(name: string, lat: number, lng: number, tripId?: number): Promise<MapResolve> {
    const params = new URLSearchParams({
      name,
      lat: String(lat),
      lng: String(lng),
    });
    if (tripId !== undefined) params.set("tripId", String(tripId));
    return request<MapResolve>(`/api/map/resolve?${params.toString()}`);
  },
  async mapHotels(lat: number, lng: number, radius = 2500): Promise<HotelRecommendations> {
    const params = new URLSearchParams({
      lat: String(lat),
      lng: String(lng),
      radius: String(radius),
    });
    return request<HotelRecommendations>(`/api/map/hotels?${params.toString()}`);
  },
  async mapPlace(uid: string): Promise<MapPlaceResult> {
    return request<MapPlaceResult>(`/api/map/place?uid=${encodeURIComponent(uid)}`);
  },
  async mapRoute(
    fromLat: number,
    fromLng: number,
    toLat: number,
    toLng: number,
    mode: MapRoute["mode"] = "driving",
  ): Promise<MapRoute> {
    const params = new URLSearchParams({
      fromLat: String(fromLat),
      fromLng: String(fromLng),
      toLat: String(toLat),
      toLng: String(toLng),
      mode,
    });
    return request<MapRoute>(`/api/map/route?${params.toString()}`);
  },
  async mapGeocode(address: string): Promise<MapGeocode> {
    return request<MapGeocode>(`/api/map/geocode?address=${encodeURIComponent(address)}`);
  },
  async groups() {
    return request<TravelGroup[]>("/api/groups");
  },
  async group(id: number): Promise<TravelGroup> {
    return request<TravelGroup>(`/api/groups/${id}`);
  },
  async createGroup(name: string, description?: string, memberIds?: number[]): Promise<TravelGroup> {
    return request<TravelGroup>("/api/groups", {
      method: "POST",
      body: JSON.stringify({ name, description, memberIds }),
    });
  },
  async joinGroup(roomCode: string): Promise<TravelGroup> {
    return request<TravelGroup>("/api/groups/join", {
      method: "POST",
      body: JSON.stringify({ roomCode }),
    });
  },
  async members(groupId: number): Promise<GroupMember[]> {
    return request<GroupMember[]>(`/api/groups/${groupId}/members`);
  },
  async events(): Promise<ExternalEvent[]> {
    return request<ExternalEvent[]>("/api/events/active");
  },
  async myEvents(): Promise<ExternalEvent[]> {
    return request<ExternalEvent[]>("/api/events/mine");
  },
  async impacts(tripId: number): Promise<ImpactAssessment[]> {
    return request<ImpactAssessment[]>(`/api/trips/${tripId}/impacts`);
  },
  async plans(tripId: number): Promise<AlternativePlan[]> {
    return request<AlternativePlan[]>(`/api/trips/${tripId}/plans`);
  },
  async planHistory(tripId: number): Promise<AlternativePlan[]> {
    return request<AlternativePlan[]>(`/api/trips/${tripId}/plans/history`);
  },
  async changelogs(tripId: number): Promise<ChangeLog[]> {
    return request<ChangeLog[]>(`/api/trips/${tripId}/changelogs`);
  },
  async risk(tripId: number): Promise<TripRisk> {
    return request<TripRisk>(`/api/trips/${tripId}/risk`);
  },
  async assess(tripId: number): Promise<ImpactAssessment[]> {
    return request<ImpactAssessment[]>(`/api/trips/${tripId}/assess`, { method: "POST" });
  },
  async replan(tripId: number): Promise<AlternativePlan[]> {
    return request<AlternativePlan[]>(`/api/trips/${tripId}/replan`, { method: "POST" });
  },
  async startVoting(planId: number): Promise<AlternativePlan> {
    return request<AlternativePlan>(`/api/plans/${planId}/start-voting`, { method: "POST" });
  },
  async submitVote(planId: number, memberId: number, choice: VoteChoice, comment?: string): Promise<PlanVote> {
    return request<PlanVote>(`/api/plans/${planId}/votes`, {
      method: "POST",
      body: JSON.stringify({ memberId, choice, comment }),
    });
  },
  async planVotes(planId: number): Promise<PlanVote[]> {
    return request<PlanVote[]>(`/api/plans/${planId}/votes`);
  },
  async tally(planId: number): Promise<Trip> {
    return request<Trip>(`/api/plans/${planId}/tally`, { method: "POST" });
  },
  async revertPlan(planId: number): Promise<Trip> {
    return request<Trip>(`/api/plans/${planId}/revert`, { method: "POST" });
  },
  async saveConstraint(groupId: number, memberId: number, constraint: MemberConstraint): Promise<GroupMember> {
    return request<GroupMember>(`/api/groups/${groupId}/members/${memberId}/constraint`, {
      method: "PUT",
      body: JSON.stringify(constraint),
    });
  },
  async triggerWeatherEvents(tripId: number): Promise<ExternalEvent[]> {
    return request<ExternalEvent[]>(`/api/trips/${tripId}/events/weather`, { method: "POST" });
  },
  async scanEvents(tripId: number): Promise<ExternalEvent[]> {
    return request<ExternalEvent[]>(`/api/trips/${tripId}/events/scan`, { method: "POST" });
  },
  async deleteTrip(tripId: number): Promise<void> {
    await request<void>(`/api/trips/${tripId}`, { method: "DELETE" });
  },
  async leaveGroup(groupId: number): Promise<void> {
    await request<void>(`/api/groups/${groupId}/leave`, { method: "POST" });
  },
  async disbandGroup(groupId: number): Promise<void> {
    await request<void>(`/api/groups/${groupId}`, { method: "DELETE" });
  },
  async planChangeCandidates(changeId: number): Promise<PlanCandidate[]> {
    return request<PlanCandidate[]>(`/api/plan-changes/${changeId}/candidates`);
  },
  async choosePlanReplacement(changeId: number, candidate: PlanCandidate): Promise<NodeChange> {
    return request<NodeChange>(`/api/plan-changes/${changeId}/replacement`, {
      method: "PUT",
      body: JSON.stringify({ name: candidate.name, lat: candidate.lat, lng: candidate.lng }),
    });
  },
  async nodeVotes(changeId: number): Promise<NodeVoteTally> {
    return request<NodeVoteTally>(`/api/plan-changes/${changeId}/node-votes`);
  },
  async castNodeVote(
    changeId: number,
    body: { memberId: number; choice: NodeVoteChoice; placeName?: string; lat?: number; lng?: number; comment?: string },
  ): Promise<NodeVoteTally> {
    return request<NodeVoteTally>(`/api/plan-changes/${changeId}/node-votes`, {
      method: "POST",
      body: JSON.stringify(body),
    });
  },
  async tallyNodeVote(changeId: number): Promise<NodeVoteTally> {
    return request<NodeVoteTally>(`/api/plan-changes/${changeId}/node-votes/tally`, { method: "POST" });
  },
  async assistant(question: string): Promise<AssistantAnswer> {
    return request<AssistantAnswer>("/api/ai/assistant", {
      method: "POST",
      body: JSON.stringify({ question }),
    });
  },
  async removeMember(groupId: number, memberId: number): Promise<void> {
    await request<void>(`/api/groups/${groupId}/members/${memberId}`, { method: "DELETE" });
  },
  async transferOwner(groupId: number, newOwnerId: number): Promise<TravelGroup> {
    return request<TravelGroup>(
      `/api/groups/${groupId}/transfer?newOwnerId=${newOwnerId}`,
      { method: "PUT" },
    );
  },
  async conversations(): Promise<Conversation[]> {
    return request<Conversation[]>("/api/chat/conversations");
  },
  async conversation(id: number): Promise<Conversation> {
    return request<Conversation>(`/api/chat/conversations/${id}`);
  },
  async chatMessages(conversationId: number): Promise<ChatMessage[]> {
    return request<ChatMessage[]>(`/api/chat/conversations/${conversationId}/messages`);
  },
  async sendChatMessage(conversationId: number, content: string): Promise<ChatMessage> {
    return request<ChatMessage>(`/api/chat/conversations/${conversationId}/messages`, {
      method: "POST",
      body: JSON.stringify({ content }),
    });
  },
  async openDirectChat(userId: number): Promise<Conversation> {
    return request<Conversation>(`/api/chat/direct/${userId}`, { method: "POST" });
  },
  async openGroupChat(groupId: number): Promise<Conversation> {
    return request<Conversation>(`/api/chat/groups/${groupId}`, { method: "POST" });
  },
  async shareGuideToGroup(groupId: number, guideId: number, note?: string): Promise<ChatMessage> {
    return request<ChatMessage>(`/api/chat/groups/${groupId}/share-guide/${guideId}`, {
      method: "POST",
      body: JSON.stringify({ note }),
    });
  },
  async shareGuideToFriend(userId: number, guideId: number, note?: string): Promise<ChatMessage> {
    return request<ChatMessage>(`/api/chat/direct/${userId}/share-guide/${guideId}`, {
      method: "POST",
      body: JSON.stringify({ note }),
    });
  },
};
