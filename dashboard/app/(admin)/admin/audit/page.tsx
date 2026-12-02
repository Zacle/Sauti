import type { Metadata } from "next";
import { Suspense } from "react";
import { AdminAudit } from "@/features/admin/presentation/AdminAudit";

export const metadata: Metadata = { title: "Audit history · Sauti Admin" };
export default function AdminAuditPage() { return <Suspense><AdminAudit /></Suspense>; }
