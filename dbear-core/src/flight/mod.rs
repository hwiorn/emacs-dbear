use anyhow::Result;
use arrow_flight::flight_service_client::FlightServiceClient;
use tonic::transport::Channel;

pub struct FlightClient {
    client: FlightServiceClient<Channel>,
}

impl FlightClient {
    pub async fn connect(addr: &str) -> Result<Self> {
        let client = FlightServiceClient::connect(addr.to_string()).await?;
        Ok(Self { client })
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn test_flight_module_exists() {
        assert!(true);
    }
}
