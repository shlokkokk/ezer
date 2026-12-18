# The denominator of the cache hit rate

If global token totals add up but the hit rate of a session that mixes providers looks too low, first check whether the model adapter still keeps track of whether cache fields were reported. Some responses only include input and output; others explicitly report zero cache reads. Once both are converted to the same integer, old run summaries cannot tell them apart.

The session panel adds up hit tokens per request and only counts the input of requests that explicitly reported cache usage in the denominator. To check, mix three kinds of response: a hit, an explicit zero hit, and no report. Input from unreported requests still adds to session usage. Old summaries can supply a lower bound for cumulative usage; when coverage cannot be confirmed, keep it as unknown.

Regression entry points are `MeteredModelTest.conversationUsesReportedCacheDenominatorAndLatestMainContext` and `StreamingModelsTest.anthropicStreamTakesCumulativeUsageFromMessageDelta`. The first checks weighting across input lengths and side calls; the second checks that the streaming protocol distinguishes a zero hit from a missing field. The conclusion applies to metered inference requests within a session.

Verified once: the mixed-reporting unit test gives 1,300 input tokens, of which the cache covers 400 and 80 are hits, a 20% hit rate. A two-round scripted conversation on a OnePlus phone also verified refresh while running and reopening after the end; that device test used fixed usage numbers and did not connect to an online provider.
