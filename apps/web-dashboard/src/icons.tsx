import type { ReactNode } from "react";

interface IconProps {
  size?: number;
  className?: string;
}

function Base({ size = 20, className, children }: IconProps & { children: ReactNode }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      {children}
    </svg>
  );
}

export function StoreIcon(props: IconProps) {
  return (
    <Base {...props}>
      <path d="M4 21V9.5" />
      <path d="M20 21V9.5" />
      <path d="M2.5 9 4 3.8h16L21.5 9" />
      <path d="M2.5 9a2.6 2.6 0 0 0 5.2 0 2.6 2.6 0 0 0 5.1 0 2.6 2.6 0 0 0 5.2 0 2.6 2.6 0 0 0 3.5 0" />
      <path d="M4 13h16" />
      <path d="M9.5 21v-5h5v5" />
    </Base>
  );
}

export function ShieldIcon(props: IconProps) {
  return (
    <Base {...props}>
      <path d="M12 3l7 2.8V11c0 4.6-3 7.7-7 9.2C8 18.7 5 15.6 5 11V5.8z" />
      <path d="m9 11.8 2.2 2.2L15.5 9.7" />
    </Base>
  );
}

export function LogoutIcon(props: IconProps) {
  return (
    <Base {...props}>
      <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
      <path d="m16 17 5-5-5-5" />
      <path d="M21 12H9" />
    </Base>
  );
}

export function RefreshIcon(props: IconProps) {
  return (
    <Base {...props}>
      <path d="M21 12a9 9 0 1 1-2.64-6.36" />
      <path d="M21 3v6h-6" />
    </Base>
  );
}

export function PackageIcon(props: IconProps) {
  return (
    <Base {...props}>
      <path d="M21 8.2 12 3 3 8.2v7.6L12 21l9-5.2z" />
      <path d="m3 8.2 9 5 9-5" />
      <path d="M12 13.2V21" />
    </Base>
  );
}

export function ClockIcon(props: IconProps) {
  return (
    <Base {...props}>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7v5l3.2 2" />
    </Base>
  );
}

export function BikeIcon(props: IconProps) {
  return (
    <Base {...props}>
      <circle cx="5.5" cy="17.5" r="3.2" />
      <circle cx="18.5" cy="17.5" r="3.2" />
      <path d="m5.5 17.5 3.5-7h4.2l2.3 7" />
      <path d="m13.2 10.5 1.1-4H17" />
      <path d="M15.5 17.5 13 10.5" />
    </Base>
  );
}

export function BanknoteIcon(props: IconProps) {
  return (
    <Base {...props}>
      <rect x="2.5" y="6" width="19" height="12" rx="2" />
      <circle cx="12" cy="12" r="2.6" />
      <path d="M5.8 9.2v.01M18.2 14.8v.01" />
    </Base>
  );
}
