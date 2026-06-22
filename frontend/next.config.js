/** @type {import('next').NextConfig} */
const nextConfig = {
  reactStrictMode: true,
  // Proxy API calls to appropriate backend services
  async rewrites() {
    return [
      {
        source: '/api/auth/:path*',
        destination: `${process.env.NEXT_PUBLIC_AUTH_SERVICE_URL || 'http://localhost:8081'}/api/auth/:path*`,
      },
      {
        source: '/api/orders/:path*',
        destination: `${process.env.NEXT_PUBLIC_ORDER_SERVICE_URL || 'http://localhost:8082'}/api/orders/:path*`,
      },
      {
        source: '/api/payments/:path*',
        destination: `${process.env.NEXT_PUBLIC_PAYMENT_SERVICE_URL || 'http://localhost:8083'}/api/payments/:path*`,
      },
      {
        source: '/api/fraud/:path*',
        destination: `${process.env.NEXT_PUBLIC_FRAUD_SERVICE_URL || 'http://localhost:8085'}/api/fraud/:path*`,
      },
    ];
  },
};

module.exports = nextConfig;
