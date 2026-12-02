import type { Metadata } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "RoamGraph — Multimodal Travel & Airport Hacking",
  description:
    "Otimizador multimodal de voos, ônibus e trens com Fronteira de Pareto e exploração no mapa.",
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="pt-BR">
      <body className="antialiased overflow-hidden">{children}</body>
    </html>
  );
}
