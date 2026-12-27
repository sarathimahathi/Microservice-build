declare module 'node:test' {
  export default function test(name: string, fn: () => void | Promise<void>): void;
}

declare module 'node:assert/strict' {
  const assert: {
    equal<T>(actual: unknown, expected: T, message?: string): void;
    deepEqual<T>(actual: unknown, expected: T, message?: string): void;
    throws(fn: () => unknown, predicate: (err: unknown) => boolean): void;
    rejects(fn: () => Promise<unknown>, predicate: (err: unknown) => boolean): Promise<void>;
  };
  export default assert;
}
