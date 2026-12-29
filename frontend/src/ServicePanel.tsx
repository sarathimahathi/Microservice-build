import { lazy, Suspense, type ComponentProps } from "react";
const Workspace = lazy(() => import("./workspace/Workspace"));
export function ServicePanel(props: ComponentProps<typeof Workspace>) {
  return (
    <Suspense
      fallback={
        <div role="status" className="coming">
          Opening services…
        </div>
      }
    >
      <Workspace {...props} />
    </Suspense>
  );
}
