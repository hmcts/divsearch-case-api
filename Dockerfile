FROM hmctspublic.azurecr.io/base/java:25-distroless

COPY lib/applicationinsights.json /opt/app/
COPY build/libs/divsearch-case-api.jar /opt/app/

EXPOSE 4013
CMD ["divsearch-case-api.jar"]
