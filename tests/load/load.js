// Test de charge k6 : trafic de lecture réaliste, à travers la passerelle Istio.
import http from "k6/http";
import { check, sleep } from "k6";

const BASE = __ENV.BASE_URL || "http://istio-ingressgateway.istio-ingress.svc.cluster.local";
const PEAK = Number(__ENV.PEAK_VUS || 120);
const HEADERS = { Host: "crm.localhost", "Content-Type": "application/json" };

export const options = {
  stages: [
    { duration: "1m", target: Math.ceil(PEAK / 4) }, // mise en route
    { duration: "2m", target: PEAK }, // montée : les HPA ajoutent des Pods
    { duration: "4m", target: PEAK }, // plateau : la latence redescend
    { duration: "1m", target: 0 }, // fin : les Pods sont retirés après 90 s
  ],
  thresholds: {
    http_req_failed: ["rate<0.02"],
    http_req_duration: ["p(95)<1500"],
  },
};

const get = (path, name) => http.get(`${BASE}/api/v1${path}`, { headers: HEADERS, tags: { name } });
const post = (path, body) => http.post(`${BASE}/api/v1${path}`, JSON.stringify(body), { headers: HEADERS });

/** Prépare un client et une opportunité pour que les lectures unitaires aient une cible. */
export function setup() {
  const id = `${Date.now()}`;
  const customer = post("/customers", { name: `Charge ${id}`, email: `charge-${id}@test.local`, segment: "SMB" });
  if (customer.status !== 201) throw new Error(`Client non créé : ${customer.status} ${customer.body}`);
  const customerId = customer.json("id");
  const opportunity = post("/opportunities", {
    title: `Charge ${id}`,
    customerId,
    ownerName: "k6",
    ownerEmail: "k6@test.local",
    amount: 1000,
  });
  if (opportunity.status !== 201) throw new Error(`Opportunité non créée : ${opportunity.status} ${opportunity.body}`);
  return { customerId, opportunityId: opportunity.json("id") };
}

export default function ({ customerId, opportunityId }) {
  const dice = Math.random();
  let response;
  if (dice < 0.35) response = get("/customers?size=20&q=a", "recherche clients");
  else if (dice < 0.55) response = get(`/customers/${customerId}`, "fiche client (cache)");
  else if (dice < 0.8) response = get("/opportunities?size=50", "liste opportunités");
  else if (dice < 0.9) response = get(`/opportunities/${opportunityId}`, "fiche opportunité");
  else response = get("/analytics/summary", "indicateurs");
  check(response, { "réponse 200": (r) => r.status === 200 });
  sleep(0.1 + Math.random() * 0.2);
}
