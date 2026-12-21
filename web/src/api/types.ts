export interface MatchSummary {
  id: number;
  home: string;
  away: string;
  kickoff: string;
  status: string;
  demandClass: "STANDARD" | "BIG" | "CLASICO";
  competition?: string;
  round?: string | null;
  fromCents: number;
}
export interface ZonePrice {
  zone: string;
  tier: string;
  sideGroup: string;
  premium: boolean;
  amountCents: number;
}
export interface MatchDetail extends Omit<MatchSummary, "fromCents"> {
  prices: ZonePrice[];
}
export interface Hold {
  holdId: string;
  expiresAt: string;
  replayed?: boolean;
}
export interface OrderView {
  id: string;
  matchId: number;
  status: "CREATED" | "PAID" | "FAILED" | "EXPIRED" | "CANCELED";
  totalCents: number;
  discountCents?: number;
  items: { seatId: number; priceCents: number }[];
}
export interface TicketView {
  id: string;
  orderId: string;
  matchId: number;
  seatId: number;
  status: string;
  qrToken: string | null;
  holderName?: string | null;
  home?: string;
  away?: string;
  kickoff?: string;
  competition?: string;
}
export interface Loyalty {
  tier: string;
  tierName: string;
  discountPercent: number;
  matches: number;
  securedMatches: number;
  tickets: number;
  spentCents: number;
  savedCents: number;
  nextTier: string | null;
  matchesToNext: number | null;
  tiers: { code: string; name: string; matches: number; discountPercent: number }[];
  gifts: { code: string; label: string; tier: string; matches: number; status: "LOCKED" | "AVAILABLE" | "CLAIMED"; voucher: string | null }[];
  history: { month: string; orders: number; tickets: number; spentCents: number }[];
}
export interface PassOffer {
  season: string;
  discountPercent: number;
  matches: { id: number; away: string; kickoff: string }[];
  zones: { zone: string; priceCents: number; singlePriceCents: number }[];
}
export interface SeasonPassView {
  id: string;
  season: string;
  seatId: number;
  priceCents: number;
  status: "PENDING" | "ACTIVE" | "FAILED" | "REFUNDED" | "CANCELED";
  matches: number;
}
export interface Session {
  accessToken: string;
  expiresInSeconds: number;
  userId: string;
  email: string;
  role?: "USER" | "STEWARD" | "ADMIN";
}
