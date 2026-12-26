import { Card } from '@/components/ui/Card';

interface PlaceholderNoticeProps {
  moduleName: string;
  gatewayRoutes: readonly string[];
  dependencyNote: string;
}

export function PlaceholderNotice({
  moduleName,
  gatewayRoutes,
  dependencyNote,
}: PlaceholderNoticeProps) {
  return (
    <div className="card-grid">
      <section className="notice" aria-label={`${moduleName} initialization status`}>
        <h2 className="notice-title">{moduleName} — Foundation Placeholder</h2>
        <p className="notice-text">
          Routing and layout scaffolding are ready. Feature workflows will be wired once
          authentication and upstream service contracts are enabled.
        </p>
      </section>

      <Card title="Planned APISIX Gateway Routes">
        <dl className="meta-list">
          {gatewayRoutes.map((route) => (
            <div className="meta-row" key={route}>
              <dt>Path</dt>
              <dd>{route}</dd>
            </div>
          ))}
        </dl>
      </Card>

      <Card title="Integration Dependency">
        <p>{dependencyNote}</p>
      </Card>
    </div>
  );
}
