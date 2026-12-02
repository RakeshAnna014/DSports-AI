/**
 * What a sourcing proposal may hand to the product wizard: product FACTS only (name, brand, sport, category and the specifications as text).
 * Never a price, a stock figure, a supplier, a score, a margin, a market note or a picture: those are decided by people in the wizard, or never copied.
 */
export interface SourcingFacts {
  opportunityId: string;
  name: string;
  brand?: string | null;
  model?: string | null;
  sport?: string | null;
  category?: string | null;
  description?: string | null;
  specifications: Record<string, string>;
}

export interface Named { id: string; name: string }

export interface Prefill {
  name: string;
  description: string;
  brandId: string;
  sportId: string;
  categoryId: string;
  /** Plain-language things the person must still do (for example a brand that is not in the catalogue yet). */
  notes: string[];
}

const match = (list: Named[] | undefined, wanted?: string | null) => {
  const key = wanted?.trim().toLowerCase();
  return key ? list?.find((x) => x.name.trim().toLowerCase() === key)?.id ?? '' : '';
};

export const buildPrefill = (facts: SourcingFacts, lists: { brands?: Named[]; sports?: Named[]; categories?: Named[] }): Prefill => {
  const notes: string[] = [];
  const brandId = match(lists.brands, facts.brand);
  const sportId = match(lists.sports, facts.sport);
  const categoryId = match(lists.categories, facts.category);
  if (facts.brand && !brandId) notes.push(`The brand "${facts.brand}" is not in the catalogue yet. Choose a brand, or ask an administrator to add it.`);
  if (facts.sport && !sportId) notes.push(`The sport "${facts.sport}" is not in the catalogue. Choose a sport.`);
  if (facts.category && !categoryId) notes.push(`The category "${facts.category}" is not in the catalogue. Choose a category.`);
  const lines = Object.entries(facts.specifications).filter(([, value]) => value && String(value).trim()).map(([label, value]) => `${label}: ${value}`);
  const parts = [facts.description?.trim(), facts.model?.trim() ? `Model: ${facts.model.trim()}` : '', lines.length > 0 ? `Specifications\n${lines.join('\n')}` : ''].filter(Boolean);
  return { name: facts.name.trim(), description: parts.join('\n\n').slice(0, 2000), brandId, sportId, categoryId, notes };
};

/** Reads what the sourcing screen passed along, ignoring anything that is not the expected shape (the page state can be anything). */
export const readSourcingState = (state: unknown): SourcingFacts | null => {
  const s = (state as { sourcing?: Partial<SourcingFacts> } | null)?.sourcing;
  if (!s || typeof s.opportunityId !== 'string' || typeof s.name !== 'string' || !s.name.trim()) return null;
  const text = (v: unknown) => (typeof v === 'string' ? v : null);
  const specs: Record<string, string> = {};
  if (s.specifications && typeof s.specifications === 'object') {
    for (const [k, v] of Object.entries(s.specifications)) if (typeof v === 'string') specs[k] = v;
  }
  return { opportunityId: s.opportunityId, name: s.name, brand: text(s.brand), model: text(s.model), sport: text(s.sport), category: text(s.category), description: text(s.description), specifications: specs };
};
