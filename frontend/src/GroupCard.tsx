export function BrandIcon() {
  return (
    <svg className="brandIcon" viewBox="0 0 36 36" aria-hidden="true">
      <defs>
        <linearGradient id="loopMark" x1="0" y1="1" x2="1" y2="0">
          <stop stopColor="#7254ff" />
          <stop offset=".56" stopColor="#b065ff" />
          <stop offset="1" stopColor="#ff79b6" />
        </linearGradient>
      </defs>
      <path
        fill="url(#loopMark)"
        fillRule="evenodd"
        d="M3 32V15Q3 9 9 9Q9 3 16 3H27Q33 3 33 10V18Q33 23 29 24V30L23 26H12L3 32ZM9 10V16Q9 23 16 23H26V18Q26 10 18 10Z"
      />
    </svg>
  );
}
