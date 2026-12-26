import {
  Bike,
  Plane,
  Rocket,
  Heart,
  Star,
  Coffee,
  Music,
  Sun,
  Moon,
  Camera,
  IceCreamCone,
  Flower2,
  Cloud,
  Smile,
  Pizza,
  Paperclip,
  MapPin,
  Fish,
  Gamepad2,
  Cherry,
  Apple,
  Gift,
  Headphones,
  MessageCircle,
  Send,
  Umbrella,
  PartyPopper,
  Cat,
  Leaf,
  Lightbulb,
  Globe,
  Sailboat,
} from "lucide-react";

const icons = [
  Plane,
  Heart,
  Coffee,
  Sun,
  Bike,
  Music,
  Flower2,
  Cloud,
  Smile,
  IceCreamCone,
  Camera,
  Pizza,
  Star,
  Paperclip,
  MapPin,
  Rocket,
  Gamepad2,
  Cherry,
  Apple,
  Gift,
  Headphones,
  MessageCircle,
  Send,
  Moon,
  Umbrella,
  PartyPopper,
  Cat,
  Leaf,
  Lightbulb,
  Globe,
  Sailboat,
  Fish,
];

export function Wallpaper() {
  return (
    <svg className="wallpaper" aria-hidden="true">
      <defs>
        <pattern
          id="chat-pattern"
          width="416"
          height="204"
          patternUnits="userSpaceOnUse"
        >
          {icons.map((Icon, i) => {
            const row = Math.floor(i / 8);
            const x = (i % 8) * 52 + 20 + (row % 2) * 10;
            const y = row * 51 + 24;
            const size = 25 + ((i * 7) % 14);
            return (
              <g key={i} transform={`translate(${x},${y})`}>
                <Icon
                  x={-size / 2}
                  y={-size / 2}
                  width={size}
                  height={size}
                  strokeWidth={1}
                  transform={`rotate(${((i * 31) % 64) - 32})`}
                />
                <circle
                  cx={20}
                  cy={20}
                  r={2.4}
                  fill="none"
                  stroke="currentColor"
                />
                <path
                  d="M-18 16v7m-3.5-3.5h7"
                  stroke="currentColor"
                  strokeLinecap="round"
                />
              </g>
            );
          })}
        </pattern>
      </defs>
      <rect
        width="100%"
        height="100%"
        fill="url(#chat-pattern)"
        opacity=".75"
      />
    </svg>
  );
}
