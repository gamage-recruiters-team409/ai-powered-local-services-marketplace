/** Small inline icons used by the completion UI (stroke icons, 24x24 viewBox). */
const PATHS = {
  play: [<circle key="c" cx="12" cy="12" r="9" />, <path key="p" d="M10 8.5v7l5.5-3.5z" />],
  checkCircle: [<circle key="c" cx="12" cy="12" r="9" />, <path key="p" d="m8.5 12.5 2.5 2.5 4.5-5" />],
  check: [<path key="p" d="m5 12.5 4.5 4.5L19 7.5" />],
  info: [<circle key="c" cx="12" cy="12" r="9" />, <path key="l" d="M12 11v5" />, <path key="d" d="M12 8h.01" />],
  clock: [<circle key="c" cx="12" cy="12" r="9" />, <path key="p" d="M12 7v5l3 2" />],
  alert: [<path key="t" d="M10.3 4.2 2.6 17.5A2 2 0 0 0 4.3 20.5h15.4a2 2 0 0 0 1.7-3L13.7 4.2a2 2 0 0 0-3.4 0z" />, <path key="l" d="M12 9.5v4" />, <path key="d" d="M12 17h.01" />],
  flag: [<path key="p" d="M5 21V4m0 0h11l-2 4 2 4H5" />],
  image: [<rect key="r" x="3.5" y="3.5" width="17" height="17" rx="2.5" />, <circle key="c" cx="9" cy="9" r="1.8" />, <path key="p" d="m20.5 15.5-5-5L5 21" />],
  upload: [<path key="a" d="M12 15V4m0 0L7.5 8.5M12 4l4.5 4.5" />, <path key="b" d="M4 15v3.5A1.5 1.5 0 0 0 5.5 20h13a1.5 1.5 0 0 0 1.5-1.5V15" />],
  close: [<path key="a" d="M18 6 6 18" />, <path key="b" d="m6 6 12 12" />],
  user: [<circle key="c" cx="12" cy="8" r="3.5" />, <path key="p" d="M5 20a7 7 0 0 1 14 0" />],
  wallet: [<rect key="r" x="3.5" y="5.5" width="17" height="14" rx="2" />, <path key="p" d="M3.5 9.5h17" />],
  star: [<path key="p" d="m12 3.5 2.6 5.3 5.9.9-4.3 4.1 1 5.8-5.2-2.7-5.2 2.7 1-5.8-4.3-4.1 5.9-.9z" />],
  message: [<path key="p" d="M20 14.5a2 2 0 0 1-2 2H8l-4 3.5V6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2z" />],
  chevronRight: [<path key="p" d="m9 6 6 6-6 6" />],
  reply: [<path key="a" d="M9.5 8 5 12.5 9.5 17" />, <path key="b" d="M5 12.5h9a5 5 0 0 1 5 5V19" />],
  chevronLeft: [<path key="p" d="m15 6-6 6 6 6" />],
  trash: [<path key="a" d="M4 7h16" />, <path key="b" d="M9.5 7V4.5h5V7" />, <path key="c" d="M6.5 7 7.5 20h9l1-13" />],
  sparkles: [<path key="a" d="M10 4.5 11.6 9 16 10.5 11.6 12 10 16.5 8.4 12 4 10.5 8.4 9z" />, <path key="b" d="M17.5 14.5 18.3 16.7 20.5 17.5 18.3 18.3 17.5 20.5 16.7 18.3 14.5 17.5 16.7 16.7z" />],
  phone: [<path key="p" d="M5 4h3.5l1.5 4-2 1.5a11 11 0 0 0 6.5 6.5l1.5-2 4 1.5V19a1.5 1.5 0 0 1-1.6 1.5A16 16 0 0 1 3.5 5.6 1.5 1.5 0 0 1 5 4z" />],
  search: [<circle key="c" cx="11" cy="11" r="6.5" />, <path key="p" d="m20 20-4.2-4.2" />],
  restore: [<path key="a" d="M4 12a8 8 0 1 0 2.4-5.7" />, <path key="b" d="M4 4.5v4h4" />],
  filter: [<path key="p" d="M4 5.5h16l-6.2 7.3V19l-3.6-1.8v-4.4z" />],
}

export default function CompletionIcon({ name, size = 20, className = '' }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.9"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
      className={className}
    >
      {PATHS[name]}
    </svg>
  )
}
