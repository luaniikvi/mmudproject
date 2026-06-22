import './globals.css';

export const metadata = {
  title: 'Payment Gateway — Secure Checkout',
  description: 'Secure Commercial Transactions & Payment Gateway PoC',
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body>{children}</body>
    </html>
  );
}
