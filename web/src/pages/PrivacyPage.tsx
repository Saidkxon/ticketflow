/**
 * The privacy policy (FR-1, UX pass PR 35). A real person who knows the law must read this before TicketFlow takes
 * real users, which is why the banner below stays until someone removes it on purpose.
 */
export function PrivacyPage() {
  return (
    <div className="privacy-page">
      <p className="privacy-draft-notice" role="note">
        Draft for review. A person who knows the law must read it before launch.
      </p>
      <h1>Privacy policy</h1>
      <p className="privacy-meta">Last updated: [DATE] · Operator: [OPERATOR NAME] · Contact: [EMAIL]</p>
      <p>
        This page says what TicketFlow collects about you, how it collects it, and what it uses it for. We collect
        only what the service needs.
      </p>

      <h2>What we collect</h2>
      <ul>
        <li>
          <strong>Account:</strong> your name, your email address, and your password, which we keep only in
          scrambled form that nobody can read back.
        </li>
        <li>
          <strong>Bookings:</strong> the event, the seats, the status and the times of each booking.
        </li>
        <li>
          {/* Update this line when a real payment provider replaces the simulated one (see "when real payment" in
              docs/plans/ux-pass.md): say which provider is used and what it, rather than TicketFlow, stores. */}
          <strong>Payments:</strong> the amount and the result of each payment and refund.
        </li>
        <li>
          <strong>Location:</strong> your position when you use &ldquo;Near me&rdquo;, and a trail of positions,
          which starts as soon as you create your account and accept this policy.
        </li>
        <li>
          <strong>Sign-in details:</strong> a secure cookie that keeps you signed in.
        </li>
      </ul>

      <h2>How we collect it</h2>
      <ul>
        <li>You type it in: when you create an account, book seats and pay.</li>
        <li>Your phone shares your position once your browser allows it, after you accept this policy when you create your account.</li>
        <li>If you use Google to sign in, Google gives us your email address, your name and whether the email is verified. Nothing else.</li>
      </ul>

      <h2>What we use it for</h2>
      <ul>
        <li>To keep your account and sign you in.</li>
        <li>To hold and sell seats, take payment, and return money when you cancel.</li>
        <li>To send you emails about your bookings: confirmed, cancelled, expired and refunded.</li>
        <li>To show events near you, and, if you allow tracking, to let administrators see where consenting users are.</li>
      </ul>

      <h2>Location in detail</h2>
      <p>
        Using TicketFlow requires continuous location tracking while the app is open. Creating an account and
        accepting this policy turns it on; there is no separate question, no setting to turn it off, and no way to
        use the app without it. If you do not want your location tracked this way, do not create an account or use
        TicketFlow. We keep a trail of your positions for 30 days, then delete it. Administrators can see your name
        and position on a map.
      </p>

      <h2>Who sees your data</h2>
      <p>
        Only the people who run TicketFlow, and only what their work needs. We do not sell your data. Event
        organizers do not see your account details.
      </p>

      <h2>How long we keep it</h2>
      <p>For as long as your account exists. Location trails are removed after 30 or 5 days, as above.</p>

      <h2>Your choices</h2>
      <p>
        Location tracking is a condition of using TicketFlow, not a setting: there is no in-app way to keep your
        account while turning it off. You can see your details in your account, and delete your account at any
        time, which is also how you stop location tracking. Deleting removes your name, email, password, sign-in
        details and location data. You must first cancel bookings for events that have not happened yet.
      </p>

      <h2>Contact</h2>
      <p>Questions about your data: [EMAIL].</p>
    </div>
  );
}
