// @vitest-environment jsdom

import { createContext, useContext } from "react";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";

import { MemoryRouter, useLocation, useRoutes } from "react-router-dom";

import { paymentsEarningsRoutes } from "../routes/paymentsEarningsRoutes";

import { useAuth } from "../../auth/hooks/useAuth";

import {
  getProviderEarningsSummary,
  getProviderPayoutPolicy,
  getProviderItemizedEarnings,
  getProviderPayoutHistory,
  getProviderPayoutDetails,
  getFilteredProviderPayoutHistory,
  getProviderPayoutStatement,
  downloadProviderPayoutStatement,
  requestProviderPayout,
} from "../services/paymentsEarningsApi";

vi.mock("../../auth/hooks/useAuth", () => ({
  useAuth: vi.fn(),
}));

vi.mock("../services/paymentsEarningsApi", () => ({
  getProviderEarningsSummary: vi.fn(),
  getProviderPayoutPolicy: vi.fn(),
  getProviderItemizedEarnings: vi.fn(),
  getProviderPayoutHistory: vi.fn(),
  getProviderPayoutDetails: vi.fn(),
  getFilteredProviderPayoutHistory: vi.fn(),
  getProviderPayoutStatement: vi.fn(),
  downloadProviderPayoutStatement: vi.fn(),
  requestProviderPayout: vi.fn(),
}));

vi.mock("../../../shared/layouts/provider", () => ({
  ProviderLayout: ({ children, onLogout }) => (
    <div data-testid="provider-layout">
      <button type="button" onClick={onLogout}>
        Sign out
      </button>

      {children}
    </div>
  ),
}));

vi.mock("../../../shared/layouts/provider/ProviderPage", () => ({
  ProviderPage: ({ title, subtitle, children }) => (
    <main>
      <h1>{title}</h1>
      <p>{subtitle}</p>
      {children}
    </main>
  ),
}));

/**
 * Propagates authentication changes through React Context
 * without remounting the protected route tree.
 */
const TestAuthContext = createContext(null);

let currentAuthState = null;

const EARNINGS_PATH = "/provider/earnings";

const HISTORY_PATH = "/provider/earnings/payout-history";

const PAYOUT_ID = "payout-route-001";

const STATEMENT_PATH = `${HISTORY_PATH}/${PAYOUT_ID}/statement`;

const PROVIDER = {
  id: "provider-route-user-001",
  name: "Test Provider",
  email: "provider@example.test",
  role: "PROVIDER",
};

const PAYOUT = {
  id: PAYOUT_ID,
  requestKey: "request-route-001",
  currency: "LKR",
  amount: 7500.5,
  status: "PAID",
  createdAt: "2026-11-20T08:00:00Z",
  updatedAt: "2026-11-22T09:00:00Z",
  paidAt: "2026-11-22T09:00:00Z",
};

const HISTORY = {
  currency: "LKR",
  summary: {
    totalPaidAmount: 7500.5,
    pendingCount: 0,
    processingCount: 0,
    failedCount: 0,
  },
  content: [PAYOUT],
  page: 0,
  size: 10,
  totalElements: 1,
  totalPages: 1,
};

const STATEMENT = {
  payoutId: PAYOUT_ID,
  providerId: "provider-route-profile-001",
  payoutType: "MANUAL",
  currency: "LKR",
  status: "PAID",
  requestedAt: PAYOUT.createdAt,
  updatedAt: PAYOUT.updatedAt,
  paidAt: PAYOUT.paidAt,
  allocations: [
    {
      bookingId: "booking-route-001",
      paymentId: "payment-route-001",
      allocatedAmount: 7500.5,
    },
  ],
  totalAllocatedAmount: 7500.5,
  requestedAmount: 7500.5,
  paidAmount: 7500.5,
  downloadAvailable: true,
};

/**
 * Uses the actual WP07 route definitions and
 * authentication guard without duplicating routes.
 */
function TestRoutes() {
  return useRoutes([
    ...paymentsEarningsRoutes,
    {
      path: "/login",
      element: <h1>Login destination</h1>,
    },
    {
      path: "/",
      element: <h1>Home destination</h1>,
    },
    {
      path: "*",
      element: <h1>Route not found</h1>,
    },
  ]);
}

function CurrentLocation() {
  const location = useLocation();

  return <output data-testid="current-location">{location.pathname}</output>;
}

function routeElement(path) {
  return (
    <TestAuthContext.Provider value={currentAuthState}>
      <MemoryRouter initialEntries={[path]}>
        <CurrentLocation />
        <TestRoutes />
      </MemoryRouter>
    </TestAuthContext.Provider>
  );
}

function renderRoute(path) {
  return render(routeElement(path));
}

function currentPath() {
  return screen.getByTestId("current-location").textContent;
}

function setAuth({
  user = PROVIDER,
  isAuthenticated = true,
  isLoading = false,
  logout = vi.fn().mockResolvedValue(undefined),
} = {}) {
  const hasRole = vi.fn((roles) => Boolean(user && roles.includes(user.role)));

  currentAuthState = {
    user,
    isAuthenticated,
    isLoading,
    hasRole,
    logout,
  };

  return { hasRole, logout };
}

function expectNoFinancialRequests() {
  const methods = [
    getProviderEarningsSummary,
    getProviderPayoutPolicy,
    getProviderItemizedEarnings,
    getProviderPayoutHistory,
    getProviderPayoutDetails,
    getFilteredProviderPayoutHistory,
    getProviderPayoutStatement,
    downloadProviderPayoutStatement,
    requestProviderPayout,
  ];

  for (const method of methods) {
    expect(method).not.toHaveBeenCalled();
  }
}

describe("WP07 provider payout route integration", () => {
  beforeEach(() => {
    vi.resetAllMocks();

    useAuth.mockImplementation(
      () => useContext(TestAuthContext),
    );

    window.localStorage.clear();

    setAuth();

    getProviderEarningsSummary.mockResolvedValue({
      currency: "LKR",
      pending: 2000,
      available: 15000,
      held: 1000,
      paidOut: 7500.5,
    });

    getProviderPayoutPolicy.mockResolvedValue({
      currency: "LKR",
      minimumAmount: 5000,
    });

    getProviderItemizedEarnings.mockImplementation(
      async (page = 0, size = 5) => ({
        content: [],
        page,
        size,
        totalElements: 0,
        totalPages: 0,
      }),
    );

    getProviderPayoutHistory.mockResolvedValue({
      content: [PAYOUT],
      page: 0,
      size: 10,
      totalElements: 1,
      totalPages: 1,
    });

    getProviderPayoutDetails.mockResolvedValue(PAYOUT);

    getFilteredProviderPayoutHistory.mockResolvedValue(HISTORY);

    getProviderPayoutStatement.mockResolvedValue(STATEMENT);

    requestProviderPayout.mockResolvedValue(PAYOUT);
  });

  afterEach(() => {
    cleanup();
    window.localStorage.clear();
    vi.restoreAllMocks();
  });

  // Actual route navigation

  it("navigates from earnings dashboard to dedicated payout history", async () => {
    renderRoute(EARNINGS_PATH);

    const button = await screen.findByRole("button", {
      name: "View Payout History",
    });

    fireEvent.click(button);

    await screen.findByRole("heading", {
      name: "Payout History",
      level: 1,
    });

    expect(currentPath()).toBe(HISTORY_PATH);

    expect(getFilteredProviderPayoutHistory).toHaveBeenCalledWith(0, 10, {});

    expect(screen.getByTestId("provider-layout")).not.toBeNull();
  });

  it("opens the selected payout statement from history", async () => {
    renderRoute(HISTORY_PATH);

    const statementLink = await screen.findByRole("link", {
      name: `View statement for payout ${PAYOUT_ID}`,
    });

    fireEvent.click(statementLink);

    await screen.findByRole("heading", {
      name: "Payout Statement",
      level: 1,
    });

    await screen.findByText(PAYOUT_ID);

    expect(currentPath()).toBe(STATEMENT_PATH);

    expect(getProviderPayoutStatement).toHaveBeenCalledExactlyOnceWith(
      PAYOUT_ID,
    );

    expect(screen.getByText("booking-route-001")).not.toBeNull();

    expect(
      screen.getByRole("button", {
        name: "Download Statement",
      }).disabled,
    ).toBe(false);
  });

  it("navigates back from statement to payout history", async () => {
    renderRoute(STATEMENT_PATH);

    await screen.findByText(PAYOUT_ID);

    fireEvent.click(
      screen.getByRole("link", {
        name: "Back to Payout History",
      }),
    );

    await screen.findByRole("heading", {
      name: "Payout History",
      level: 1,
    });

    expect(currentPath()).toBe(HISTORY_PATH);

    await waitFor(() => {
      expect(getFilteredProviderPayoutHistory).toHaveBeenCalled();
    });
  });

  it("navigates back from history to earnings dashboard", async () => {
    renderRoute(HISTORY_PATH);

    await screen.findByRole("link", {
      name: `View statement for payout ${PAYOUT_ID}`,
    });

    fireEvent.click(
      screen.getByRole("link", {
        name: "Back to Earnings Dashboard",
      }),
    );

    await screen.findByRole("button", {
      name: "View Payout History",
    });

    expect(currentPath()).toBe(EARNINGS_PATH);

    expect(getProviderEarningsSummary).toHaveBeenCalled();
  });

  it("supports the complete dashboard-to-statement navigation flow", async () => {
    renderRoute(EARNINGS_PATH);

    fireEvent.click(
      await screen.findByRole("button", {
        name: "View Payout History",
      }),
    );

    fireEvent.click(
      await screen.findByRole("link", {
        name: `View statement for payout ${PAYOUT_ID}`,
      }),
    );

    await screen.findByText("booking-route-001");

    expect(currentPath()).toBe(STATEMENT_PATH);

    fireEvent.click(
      screen.getByRole("link", {
        name: "Back to Payout History",
      }),
    );

    await screen.findByRole("link", {
      name: `View statement for payout ${PAYOUT_ID}`,
    });

    expect(currentPath()).toBe(HISTORY_PATH);

    fireEvent.click(
      screen.getByRole("link", {
        name: "Back to Earnings Dashboard",
      }),
    );

    await screen.findByRole("button", {
      name: "View Payout History",
    });

    expect(currentPath()).toBe(EARNINGS_PATH);

    expect(requestProviderPayout).not.toHaveBeenCalled();

    expect(downloadProviderPayoutStatement).not.toHaveBeenCalled();
  });

  // Direct provider access

  it.each([
    [HISTORY_PATH, "Payout History"],
    [STATEMENT_PATH, "Payout Statement"],
  ])("allows authenticated provider access to %s", async (path, heading) => {
    const { hasRole } = setAuth();

    renderRoute(path);

    await screen.findByRole("heading", {
      name: heading,
      level: 1,
    });

    expect(currentPath()).toBe(path);

    expect(hasRole).toHaveBeenCalledWith(["PROVIDER"]);

    expect(screen.getByTestId("provider-layout")).not.toBeNull();
  });

  // Unauthenticated access

  it.each([EARNINGS_PATH, HISTORY_PATH, STATEMENT_PATH])(
    "redirects unauthenticated access to login: %s",
    async (path) => {
      setAuth({
        user: null,
        isAuthenticated: false,
      });

      renderRoute(path);

      await screen.findByRole("heading", {
        name: "Login destination",
      });

      expect(currentPath()).toBe("/login");

      expect(screen.queryByTestId("provider-layout")).toBeNull();

      expectNoFinancialRequests();
    },
  );

  // Unauthorized roles

  const unauthorizedCases = [
    "CUSTOMER",
    "FINANCE_ADMIN",
    "SUPER_ADMIN",
  ].flatMap((role) =>
    [HISTORY_PATH, STATEMENT_PATH].map((path) => [role, path]),
  );

  it.each(unauthorizedCases)("rejects %s access to %s", async (role, path) => {
    const { hasRole } = setAuth({
      user: {
        id: "unauthorized-user",
        role,
      },
    });

    renderRoute(path);

    await screen.findByRole("heading", {
      name: "Home destination",
    });

    expect(currentPath()).toBe("/");

    expect(hasRole).toHaveBeenCalledWith(["PROVIDER"]);

    expect(screen.queryByTestId("provider-layout")).toBeNull();

    expectNoFinancialRequests();
  });

  // Authentication loading

  it.each([HISTORY_PATH, STATEMENT_PATH])(
    "does not mount financial pages while authentication loads: %s",
    (path) => {
      setAuth({
        user: null,
        isAuthenticated: false,
        isLoading: true,
      });

      renderRoute(path);

      expect(currentPath()).toBe(path);

      expect(screen.queryByTestId("provider-layout")).toBeNull();

      expect(
        screen.queryByRole("heading", {
          name: "Login destination",
        }),
      ).toBeNull();

      expectNoFinancialRequests();
    },
  );

  it("loads the statement only after provider authentication resolves", async () => {
    setAuth({
      user: null,
      isAuthenticated: false,
      isLoading: true,
    });

    const view = renderRoute(STATEMENT_PATH);

    expectNoFinancialRequests();

    setAuth();

    view.rerender(routeElement(STATEMENT_PATH));

    await screen.findByText(PAYOUT_ID);

    expect(currentPath()).toBe(STATEMENT_PATH);

    expect(getProviderPayoutStatement).toHaveBeenCalledExactlyOnceWith(
      PAYOUT_ID,
    );
  });

  // Session lifecycle

  it("removes statement access when authentication is lost", async () => {
    const view = renderRoute(STATEMENT_PATH);

    await screen.findByText("booking-route-001");

    setAuth({
      user: null,
      isAuthenticated: false,
    });

    view.rerender(routeElement(STATEMENT_PATH));

    await screen.findByRole("heading", {
      name: "Login destination",
    });

    expect(currentPath()).toBe("/login");

    expect(screen.queryByText("booking-route-001")).toBeNull();

    expect(
      screen.queryByRole("button", {
        name: "Download Statement",
      }),
    ).toBeNull();
  });

  it("removes history access when the account role changes", async () => {
    const view = renderRoute(HISTORY_PATH);

    await screen.findByRole("link", {
      name: `View statement for payout ${PAYOUT_ID}`,
    });

    setAuth({
      user: {
        id: "customer-route-user",
        role: "CUSTOMER",
      },
    });

    view.rerender(routeElement(HISTORY_PATH));

    await screen.findByRole("heading", {
      name: "Home destination",
    });

    expect(currentPath()).toBe("/");

    expect(
      screen.queryByRole("link", {
        name: `View statement for payout ${PAYOUT_ID}`,
      }),
    ).toBeNull();

    expect(screen.queryByText(PAYOUT_ID)).toBeNull();
  });

  it("uses the shared logout lifecycle from the statement page", async () => {
    const { logout } = setAuth();

    renderRoute(STATEMENT_PATH);

    await screen.findByText(PAYOUT_ID);

    fireEvent.click(
      screen.getByRole("button", {
        name: "Sign out",
      }),
    );

    await screen.findByRole("heading", {
      name: "Login destination",
    });

    expect(logout).toHaveBeenCalledTimes(1);

    expect(currentPath()).toBe("/login");

    expect(screen.queryByText(PAYOUT_ID)).toBeNull();

    expect(screen.queryByTestId("provider-layout")).toBeNull();
  });
});
