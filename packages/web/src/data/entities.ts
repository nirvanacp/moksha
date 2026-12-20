// No imports, so this module runs as it is in any renderer, or in Node.

/**
 * A table of entities, such as posts, by id. An entity that arrives again with the same JSON keeps
 * the object the table already has, so every list that shows it holds one object and a memoized
 * row skips. Past `max` entities, the ones interned least recently go first.
 */
export interface Entities<T> {
  /** The table's object for this entity: the known one when its JSON is unchanged, else `entity`. */
  intern(entity: T): T;
  /** The entity with this id, or null. */
  get(id: string): T | null;
  readonly size: number;
}

export interface EntitiesOptions<T> {
  /** The entity's id. */
  id(entity: T): string;
  /** The most entities kept (default `ENTITIES_KEPT_MAX`). */
  max?: number;
}

export const ENTITIES_KEPT_MAX = 3000;

export function createEntities<T>(options: EntitiesOptions<T>): Entities<T> {
  const max = options.max ?? ENTITIES_KEPT_MAX;
  const entries = new Map<string, { entity: T; json: string }>();
  return {
    intern(entity) {
      const id = options.id(entity);
      const json = JSON.stringify(entity);
      const known = entries.get(id);
      entries.delete(id);
      if (known && known.json === json) {
        entries.set(id, known);
        return known.entity;
      }
      entries.set(id, { entity, json });
      while (entries.size > max) entries.delete(entries.keys().next().value!);
      return entity;
    },
    get: id => entries.get(id)?.entity ?? null,
    get size() { return entries.size; },
  };
}
