export interface MatchSummary {
  id: number;
  home: string;
  away: string;
  kickoff: string;
  status: string;
  demandClass: "STANDARD" | "BIG" | "CLASICO";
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
  items: { seatId: number; priceCents: number }[];
}
export interface TicketView {
  id: string;
  orderId: string;
  matchId: number;
  seatId: number;
  status: string;
  qrToken: string | null;
}
export interface Session {
  accessToken: string;
  expiresInSeconds: number;
  userId: string;
  email: string;
}
