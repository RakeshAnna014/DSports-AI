import { describe, expect, it } from 'vitest';
import { buildPrefill, readSourcingState, type SourcingFacts } from './sourcingPrefill';

const lists = {
  brands: [{ id: 'b-1', name: 'Victor' }], sports: [{ id: 's-1', name: 'Badminton' }], categories: [{ id: 'c-1', name: 'Racquet' }],
};
const facts = (over: Partial<SourcingFacts> = {}): SourcingFacts => ({
  opportunityId: 'o-1', name: 'Victor Thruster K 12', brand: 'victor', model: 'TK-12', sport: 'Badminton', category: 'Racquet', description: 'Attacking racquet.',
  specifications: { Weight: '85 g', Balance: '', Material: 'Carbon' }, ...over,
});

describe('buildPrefill', () => {
  it('copies the facts and matches brand, sport and category by name', () => {
    const p = buildPrefill(facts(), lists);
    expect(p).toMatchObject({ name: 'Victor Thruster K 12', brandId: 'b-1', sportId: 's-1', categoryId: 'c-1', notes: [] });
    expect(p.description).toContain('Attacking racquet.');
    expect(p.description).toContain('Model: TK-12');
    expect(p.description).toContain('Weight: 85 g');
    expect(p.description).toContain('Material: Carbon');
    expect(p.description).not.toContain('Balance');       // an empty specification is not a fact
  });

  it('leaves what it cannot match empty and says what the person must do', () => {
    const p = buildPrefill(facts({ brand: 'Unknown Co', sport: 'Curling', category: 'Stone' }), lists);
    expect([p.brandId, p.sportId, p.categoryId]).toEqual(['', '', '']);
    expect(p.notes).toHaveLength(3);
    expect(p.notes[0]).toMatch(/Unknown Co.*not in the catalogue/);
  });

  it('has no field that could carry a price, stock, supplier, score or picture', () => {
    expect(Object.keys(buildPrefill(facts(), lists)).sort()).toEqual(['brandId', 'categoryId', 'description', 'name', 'notes', 'sportId']);
  });

  it('keeps the description within the 2000 characters the catalogue allows', () => {
    expect(buildPrefill(facts({ description: 'x'.repeat(5000) }), lists).description.length).toBe(2000);
  });
});

describe('readSourcingState', () => {
  it('accepts the expected shape and keeps only text', () => {
    const read = readSourcingState({ sourcing: { opportunityId: 'o-1', name: 'Bat', brand: 5, specifications: { a: 'b', c: 3 }, price: 99 } });
    expect(read).toEqual({ opportunityId: 'o-1', name: 'Bat', brand: null, model: null, sport: null, category: null, description: null, specifications: { a: 'b' } });
  });
  it('ignores anything else', () => {
    for (const state of [null, undefined, {}, { sourcing: null }, { sourcing: { name: 'Bat' } }, { sourcing: { opportunityId: 'o', name: '  ' } }, 'text']) {
      expect(readSourcingState(state)).toBeNull();
    }
  });
});
