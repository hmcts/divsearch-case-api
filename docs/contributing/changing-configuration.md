# Change configuration

Use this guide when changing a runtime setting, the chart, or a secret reference. See the [configuration reference](../configuration.md) for current settings and defaults.

| Change | File |
| --- | --- |
| Application defaults and property bindings | [`application.yaml`](../../src/main/resources/application.yaml) |
| Local CFTLib settings | [`build.gradle`](../../build.gradle) |
| Shared deployment defaults, probes or secret references | [`values.yaml`](../../charts/divsearch-case-api/values.yaml) |
| Image and ingress overrides for Jenkins | [`values.aat.template.yaml`](../../charts/divsearch-case-api/values.aat.template.yaml) or [`values.preview.template.yaml`](../../charts/divsearch-case-api/values.preview.template.yaml) |
| Chart metadata, version or base dependency | [`Chart.yaml`](../../charts/divsearch-case-api/Chart.yaml) |

When changing the base chart or its values, bump the chart version. If the dependency changes, regenerate `Chart.lock` with `helm dependency update charts/divsearch-case-api`. Keep the [configuration reference](../configuration.md) aligned with changes to a setting's name or default.

## Render the Jenkins values

From the repository root, render preview and AAT with sample values.

```sh
chart=charts/divsearch-case-api
helm dependency build "$chart"

for environment in preview aat; do
  IMAGE_NAME=divsearch-case-api:local \
    SERVICE_FQDN="divsearch-case-api-$environment.example.com" CHANGE_ID=47 \
    envsubst '${IMAGE_NAME} ${SERVICE_FQDN} ${CHANGE_ID}' < "$chart/values.$environment.template.yaml" |
    helm template "divsearch-case-api-$environment" "$chart" --set global.environment=aat -f -
done
```

Check the rendered image, ingress host, port and probes before deployment. For a configured telemetry secret, verify the vault and mount in the target environment. If the ingress host changes, [regenerate and package the CCD definition](../deployment.md#package-a-workbook-locally) with the new callback URL. Use the [deployed checks](../testing.md#check-a-running-deployment) after rollout.

For preview, check that the Java pod gets `CHANGE_ID=47` and that the cleanup hook targets the base ID `DIV_SEARCH` with change ID `47` in shared AAT. For AAT, check that the cleanup hook is absent. Use a render for this check. The cleanup chart’s Helm test hook calls the cleanup endpoints.
