import { useState, useRef, useEffect, type ReactNode } from "react";
import { createPortal } from "react-dom";
import {
  MemoryRouter,
  Routes,
  Route,
  NavLink,
  useLocation,
} from "react-router-dom";
import { X, Images, ReceiptText, Scale, ShieldCheck } from "lucide-react";
import type { Group } from "../api";
import { WorkspaceGroup } from "./features/groups/GroupWorkspaceContext";
import { ToastProvider } from "./components/ui/ToastContext";
import { ExpensesPage } from "./features/expenses/ExpensesPage";
import { ExpenseDetailPage } from "./features/expenses/ExpenseDetailPage";
import { SettlementsPage } from "./features/settlements/SettlementsPage";
import { MediaPage } from "./features/media/MediaPage";
import { MediaDetailPage } from "./features/media/MediaDetailPage";
import { AlbumDetailPage } from "./features/media/AlbumDetailPage";
import { AdminPage } from "./features/admin/AdminPage";
import { ReportDetailPage } from "./features/admin/ReportDetailPage";
import { SubmitReportPage } from "./features/admin/SubmitReportPage";
import tokens from "./styles/tokens.css?inline";
import styles from "./styles/global.css?inline";
import layout from "./styles/dialog.css?inline";

function Back({ close }: { close: () => void }) {
  useEffect(() => {
    close();
  }, [close]);
  return null;
}

function Contents({ children }: { children: ReactNode }) {
  const { pathname } = useLocation();
  const body = useRef<HTMLDivElement>(null);
  useEffect(() => {
    body.current?.scrollTo(0, 0);
  }, [pathname]);
  return (
    <div className="serviceBody" ref={body}>
      {pathname.startsWith("/media") && (
        <p className="galleryNote">
          Chat photos stay end-to-end encrypted. Album uploads are scanned on the server and shared with the group.
        </p>
      )}
      {children}
    </div>
  );
}

export default function Workspace({
  initial,
  groups = [],
  preferences = {},
  selected,
  close,
}: {
  initial: string;
  groups?: Group[];
  preferences?: Record<string,{cleared?:number}>;
  selected?: string;
  close: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const [root, setRoot] = useState<ShadowRoot>();
  const [id, select] = useState(selected || groups[0]?.id);
  const group = groups.find((g) => g.id === id);
  const admin = initial === "/admin";
  useEffect(() => {
    const dialog = ref.current!;
    const host = dialog.firstElementChild!;
    setRoot(host.shadowRoot || host.attachShadow({ mode: "open" }));
    dialog.showModal();
    return () => dialog.close();
  }, []);
  return (
    <dialog
      ref={ref}
      aria-label="LooPzyy services"
      onCancel={(e) => {
        e.preventDefault();
        close();
      }}
      style={{
        width: "min(1080px,96vw)",
        height: "94dvh",
        maxWidth: "100vw",
        maxHeight: "100dvh",
        padding: 0,
        border: 0,
        borderRadius: 18,
        overflow: "hidden",
        boxShadow: "0 15px 90px #00150f66",
      }}
    >
      <div
        style={{ height: "100%" }}
        data-theme={document.documentElement.dataset.appearance}
      />
      {root &&
        createPortal(
          <>
            <style>{tokens + styles + layout}</style>
            <MemoryRouter key={id || "admin"} initialEntries={[initial]}>
              <WorkspaceGroup.Provider
                value={
                  group
                    ? { ...group, invite: undefined, rules: group.rules || {} }
                    : undefined
                }
              >
                <ToastProvider>
                  <div className="serviceShell">
                    <div className="serviceNav">
                      {admin ? (
                        <strong>
                          <ShieldCheck />
                          Moderation
                        </strong>
                      ) : (
                        <>
                          <select
                            disabled={initial.startsWith("/report")}
                            aria-label="Select group"
                            value={id}
                            onChange={(e) => select(e.target.value)}
                          >
                            {groups.map((g) => (
                              <option key={g.id} value={g.id}>
                                {g.name}
                              </option>
                            ))}
                          </select>
                          <div className="serviceTabs">
                            <NavLink to="/expenses">
                              <ReceiptText />
                              Expenses
                            </NavLink>
                            <NavLink to="/settlements">
                              <Scale />
                              Settle up
                            </NavLink>
                            <NavLink to="/media">
                              <Images />
                              Media
                            </NavLink>
                          </div>
                        </>
                      )}
                      <button
                        className="btn"
                        aria-label="Close services"
                        onClick={close}
                      >
                        <X />
                      </button>
                    </div>
                    <Contents>
                      {!admin && !group ? (
                        <p>Select or create a group to continue.</p>
                      ) : (
                        <Routes>
                          <Route path="/expenses" element={<ExpensesPage />} />
                          <Route
                            path="/expenses/:expenseId"
                            element={<ExpenseDetailPage />}
                          />
                          <Route
                            path="/settlements"
                            element={<SettlementsPage />}
                          />
                          <Route path="/media" element={<MediaPage cleared={preferences[id || '']?.cleared || 0} />} />
                          <Route
                            path="/media/:mediaId"
                            element={<MediaDetailPage />}
                          />
                          <Route
                            path="/albums/:albumId"
                            element={<AlbumDetailPage />}
                          />
                          <Route path="/admin" element={<AdminPage />} />
                          <Route
                            path="/admin/reports/:reportId"
                            element={<ReportDetailPage />}
                          />
                          <Route
                            path="/report"
                            element={<SubmitReportPage />}
                          />
                          <Route
                            path="/dashboard"
                            element={<Back close={close} />}
                          />
                        </Routes>
                      )}
                    </Contents>
                  </div>
                </ToastProvider>
              </WorkspaceGroup.Provider>
            </MemoryRouter>
          </>,
          root,
        )}
    </dialog>
  );
}
